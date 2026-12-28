package com.lyra.music.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.lyra.music.core.CtrSeek
import com.lyra.music.core.LyraApi
import com.lyra.music.core.OfflineFormat
import com.lyra.music.core.OfflineStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decrypting, seekable data source for offline .lyra files (AES-256-CTR).
 * A fresh [Cipher] is initialised at the exact requested byte offset, so
 * ExoPlayer can seek and re-buffer without reading the file from the start.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class LyraCipherDataSource(
    private val key: SecretKeySpec,
    private val resolve: (Long) -> File?,
) : DataSource {

    private var raf: RandomAccessFile? = null
    private var cipher: Cipher? = null
    private var remaining = 0L
    private var uri: Uri? = null
    private val tmp = ByteArray(CHUNK)
    private var plainBuf = ByteArray(0)
    private var plainPos = 0
    private var plainLen = 0

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long {
        close()
        val id = dataSpec.uri.lastPathSegment?.toLongOrNull()
            ?: throw IOException("无效的离线音频地址")
        val file = resolve(id) ?: throw FileNotFoundException("离线文件不存在")
        val r = RandomAccessFile(file, "r")
        try {
            val header = ByteArray(OfflineFormat.HEADER_SIZE)
            r.readFully(header)
            if (String(header, 0, 4, Charsets.US_ASCII) != OfflineFormat.MAGIC || header[4] != OfflineFormat.VERSION) {
                throw IOException("离线文件格式不正确")
            }
            val iv = header.copyOfRange(5, OfflineFormat.HEADER_SIZE)
            val dataLen = r.length() - OfflineFormat.HEADER_SIZE
            val start = dataSpec.position
            if (start < 0 || start > dataLen) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            val available = dataLen - start
            val toRead = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, available) else available

            val c = Cipher.getInstance("AES/CTR/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(CtrSeek.counterFor(iv, CtrSeek.blockOf(start))))
            r.seek(OfflineFormat.HEADER_SIZE + CtrSeek.blockOf(start) * 16)
            var skip = CtrSeek.skipInBlock(start)
            while (skip > 0) {
                val n = minOf(skip, 16)
                r.readFully(tmp, 0, n)
                c.update(tmp, 0, n) // decrypted bytes before the requested offset are discarded
                skip -= n
            }
            raf = r
            cipher = c
            remaining = toRead
            plainBuf = ByteArray(0)
            plainPos = 0
            plainLen = 0
            uri = dataSpec.uri
            return toRead
        } catch (e: Exception) {
            r.close()
            throw if (e is IOException) e else IOException("无法打开离线文件", e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (plainPos < plainLen) {
            val n = minOf(length, plainLen - plainPos)
            System.arraycopy(plainBuf, plainPos, buffer, offset, n)
            plainPos += n
            return n
        }
        val r = raf ?: return C.RESULT_END_OF_INPUT
        val c = cipher ?: return C.RESULT_END_OF_INPUT
        if (remaining <= 0) return C.RESULT_END_OF_INPUT

        // Always consume at least one AES block so update()/doFinal() return bytes.
        val want = minOf(maxOf(length, 16).toLong(), remaining, CHUNK.toLong()).toInt()
        var got = 0
        while (got < want) {
            val n = r.read(tmp, got, want - got)
            if (n < 0) break
            got += n
        }
        if (got <= 0) {
            remaining = 0
            return C.RESULT_END_OF_INPUT
        }
        remaining -= got
        val out: ByteArray = if (remaining == 0L) {
            val head = c.update(tmp, 0, got)
            val tail = c.doFinal()
            if (head.isEmpty()) tail else head + tail
        } else {
            c.update(tmp, 0, got)
        }
        if (out.isEmpty()) return read(buffer, offset, length)
        val copy = minOf(out.size, length)
        System.arraycopy(out, 0, buffer, offset, copy)
        if (copy < out.size) {
            plainBuf = out
            plainPos = copy
            plainLen = out.size
        } else {
            plainBuf = ByteArray(0)
            plainPos = 0
            plainLen = 0
        }
        return copy
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            raf?.close()
        } catch (_: IOException) {
        }
        raf = null
        cipher = null
        remaining = 0
        plainBuf = ByteArray(0)
        plainPos = 0
        plainLen = 0
    }

    private companion object {
        const val CHUNK = 64 * 1024
    }
}

/**
 * Routes Media3 requests: "lyra://offline/{id}" is decrypted from local storage,
 * everything else ("lyra://stream/{id}") is fetched from the pinned HTTPS client.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class LyraDataSource(private val offline: OfflineStore, private val apiProvider: () -> LyraApi?) : DataSource {

    private val listeners = mutableListOf<TransferListener>()
    private var delegate: DataSource? = null
    private var uri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val id = dataSpec.uri.lastPathSegment?.toLongOrNull()
        val d: DataSource
        val spec: DataSpec
        if (dataSpec.uri.host == HOST_OFFLINE && id != null) {
            d = LyraCipherDataSource(offline.key) { offline.fileFor(it) }
            spec = dataSpec
        } else {
            val api = apiProvider() ?: throw IOException("尚未登录")
            d = OkHttpDataSource.Factory(api.client).createDataSource()
            spec = if (id != null) dataSpec.buildUpon().setUri(api.streamUrl(id)).build() else dataSpec
        }
        listeners.forEach { d.addTransferListener(it) }
        delegate = d
        return d.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = uri

    override fun close() {
        delegate?.close()
        delegate = null
    }

    companion object {
        const val HOST_OFFLINE = "offline"
        const val HOST_STREAM = "stream"

        fun uriFor(trackId: Long, offline: Boolean): Uri =
            Uri.Builder().scheme("lyra").authority(if (offline) HOST_OFFLINE else HOST_STREAM).appendPath(trackId.toString()).build()
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
class LyraDataSourceFactory(private val offline: OfflineStore, private val apiProvider: () -> LyraApi?) : DataSource.Factory {
    override fun createDataSource(): DataSource = LyraDataSource(offline, apiProvider)
}
