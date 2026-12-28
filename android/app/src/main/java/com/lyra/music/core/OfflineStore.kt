package com.lyra.music.core

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Metadata of one encrypted offline track. */
@Serializable
data class OfflineTrack(
    val id: Long,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0,
    val format: String = "",
    val bytes: Long = 0,
    val coverUrl: String = "",
    val downloadedAt: Long = 0,
    val fileName: String = "",
)

/** On-disk layout of an encrypted offline file: "LYRA" | version(1) | IV(16) | AES-CTR ciphertext. */
object OfflineFormat {
    const val MAGIC = "LYRA"
    const val VERSION: Byte = 1
    const val IV_SIZE = 16
    const val HEADER_SIZE = 4 + 1 + IV_SIZE
}

/**
 * AES-256-CTR counter arithmetic. The 16-byte IV is used as the initial counter
 * block; the low 8 bytes are incremented by the block index so any byte offset
 * can be decrypted independently (needed for seeking and HTTP-style range reads).
 */
object CtrSeek {
    fun counterFor(iv: ByteArray, blockIndex: Long): ByteArray {
        require(iv.size == 16) { "IV must be 16 bytes" }
        val counter = iv.copyOf(16)
        var add = blockIndex
        var i = 15
        while (i >= 8 && add != 0L) {
            val sum = (counter[i].toInt() and 0xFF) + (add and 0xFF).toInt()
            counter[i] = sum.toByte()
            add = (add ushr 8) + (sum ushr 8)
            i--
        }
        return counter
    }

    fun blockOf(position: Long): Long = position / 16
    fun skipInBlock(position: Long): Int = (position % 16).toInt()
}

/**
 * Encrypted offline library stored in the app's private files directory.
 * Audio is encrypted with a random per-install 256-bit key that is itself kept
 * encrypted by the Android Keystore (see [SecureStore]).
 */
class OfflineStore(context: Context, private val secure: SecureStore) {

    private val dir = File(context.applicationContext.filesDir, "offline").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val gate = Semaphore(2) // at most two downloads at once (battery / disk friendly)

    private val _items = MutableStateFlow<Map<Long, OfflineTrack>>(emptyMap())
    val items: StateFlow<Map<Long, OfflineTrack>> = _items.asStateFlow()

    /** trackId -> 0f..1f, or -1f when the server did not send a length. */
    private val _progress = MutableStateFlow<Map<Long, Float>>(emptyMap())
    val progress: StateFlow<Map<Long, Float>> = _progress.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Per-install data key, unwrapped from the Keystore-protected vault on first use. */
    val key: SecretKeySpec by lazy {
        val stored = secure.get(KEY_ALIAS)
        val raw = if (stored != null) {
            try {
                Base64.decode(stored, Base64.NO_WRAP)
            } catch (_: Exception) {
                null
            }
        } else null
        if (raw != null && raw.size == 32) {
            SecretKeySpec(raw, "AES")
        } else {
            val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
            secure.put(KEY_ALIAS, Base64.encodeToString(fresh, Base64.NO_WRAP))
            SecretKeySpec(fresh, "AES")
        }
    }

    init {
        _items.value = loadIndex()
        cleanupTemp()
    }

    fun isDownloaded(id: Long): Boolean = _items.value.containsKey(id)

    fun fileFor(id: Long): File? {
        val name = _items.value[id]?.fileName ?: return null
        val f = File(dir, name)
        return if (f.isFile) f else null
    }

    fun download(track: Track, api: LyraApi) {
        if (_items.value.containsKey(track.id) || jobs.containsKey(track.id)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            gate.withPermit { runDownload(track, api) }
        }
        jobs[track.id] = job
        job.invokeOnCompletion { jobs.remove(track.id, job) }
        job.start()
    }

    private suspend fun runDownload(track: Track, api: LyraApi) {
        _progress.update { it + (track.id to 0f) }
        val tmp = File(dir, "${track.id}.part")
        val target = File(dir, "${track.id}.lyra")
        try {
            val iv = ByteArray(OfflineFormat.IV_SIZE).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(iv))
            }
            val req = Request.Builder().url(api.streamUrl(track.id)).build()
            api.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw ApiException(resp.code, "下载失败（${resp.code}）")
                val body = resp.body ?: throw NetworkException("下载失败：响应为空")
                val total = body.contentLength()
                var done = 0L
                FileOutputStream(tmp).use { out ->
                    out.write(OfflineFormat.MAGIC.toByteArray(Charsets.US_ASCII))
                    out.write(OfflineFormat.VERSION.toInt())
                    out.write(iv)
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            currentCoroutineContext().ensureActive()
                            if (n == 0) continue
                            val enc = cipher.update(buf, 0, n)
                            if (enc != null && enc.isNotEmpty()) out.write(enc)
                            done += n
                            val p = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f
                            _progress.update { it + (track.id to p) }
                        }
                        val tail = cipher.doFinal()
                        if (tail.isNotEmpty()) out.write(tail)
                    }
                    out.fd.sync()
                }
                val plainBytes = tmp.length() - OfflineFormat.HEADER_SIZE
                if (plainBytes <= 0) throw NetworkException("下载内容为空")
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) throw IOException("无法保存离线文件")
                val entry = OfflineTrack(
                    id = track.id, title = track.title, artist = track.artist, album = track.album,
                    durationMs = track.durationMs, format = track.format, bytes = plainBytes,
                    coverUrl = track.coverUrl, downloadedAt = System.currentTimeMillis(), fileName = target.name,
                )
                val updated = _items.value + (track.id to entry)
                _items.value = updated
                saveIndex(updated)
            }
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            _messages.tryEmit(e.message ?: "下载失败")
        } finally {
            _progress.update { it - track.id }
        }
    }

    fun delete(id: Long) {
        jobs[id]?.cancel()
        val entry = _items.value[id] ?: return
        File(dir, entry.fileName).delete()
        File(dir, "$id.part").delete()
        val updated = _items.value - id
        _items.value = updated
        saveIndex(updated)
    }

    fun clearAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        dir.listFiles()?.forEach { it.delete() }
        _items.value = emptyMap()
        saveIndex(emptyMap())
    }

    private fun loadIndex(): Map<Long, OfflineTrack> {
        val raw = secure.get(INDEX_KEY) ?: return emptyMap()
        return try {
            val list = ApiJson.json.decodeFromString<List<OfflineTrack>>(raw)
            list.filter { File(dir, it.fileName).isFile }.associateBy { it.id }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveIndex(items: Map<Long, OfflineTrack>) {
        try {
            secure.put(INDEX_KEY, ApiJson.json.encodeToString(items.values.toList()))
        } catch (_: Exception) {
            // Index is rebuilt from disk on next launch only if the vault is readable; keep going.
        }
    }

    /** Removes leftovers from interrupted downloads. */
    private fun cleanupTemp() {
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") || (f.name.endsWith(".lyra") && _items.value.values.none { it.fileName == f.name })) {
                f.delete()
            }
        }
    }

    private companion object {
        const val INDEX_KEY = "offline_index"
        const val KEY_ALIAS = "offline_data_key"
    }
}
