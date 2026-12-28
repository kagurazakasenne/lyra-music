package com.lyra.music.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.lyra.music.core.LyraApi
import com.lyra.music.core.OfflineStore
import com.lyra.music.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class QueueItem(
    val trackId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String,
    val durationMs: Long,
)

data class PlayerUiState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentTrackId: Long = -1,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val coverUrl: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_ALL,
    val queue: List<QueueItem> = emptyList(),
    val currentIndex: Int = -1,
    val playingOffline: Boolean = false,
    val error: String? = null,
)

/**
 * Single app-wide player. Owned by the Application container so the UI and the
 * MediaSessionService share one ExoPlayer instance (no binding boilerplate,
 * playback keeps running in the background while the service is foreground).
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerController(
    context: Context,
    private val offline: OfflineStore,
    private val apiProvider: () -> LyraApi?,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val known = HashMap<Long, QueueItem>()

    /** Called when a track becomes the current item of the queue. */
    var onTrackStarted: ((Long) -> Unit)? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    val player: ExoPlayer by lazy {
        ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(LyraDataSourceFactory(offline, apiProvider)))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true, // pause on audio focus loss, duck, resume
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(15_000)
            .build()
            .also { exo ->
                exo.repeatMode = Player.REPEAT_MODE_ALL
                exo.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.update { it.copy(isPlaying = isPlaying) }
                        if (isPlaying) refreshProgress()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING) }
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        onItemChanged(exo, mediaItem, reason)
                    }

                    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                        _state.update { it.copy(shuffle = shuffleModeEnabled) }
                    }

                    override fun onRepeatModeChanged(repeatMode: Int) {
                        _state.update { it.copy(repeatMode = repeatMode) }
                    }

                    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                        syncQueue(exo)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        _state.update { it.copy(error = friendlyError(error), isBuffering = false) }
                    }
                })
            }
    }

    private fun friendlyError(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        -> "网络连接中断，无法播放"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "服务器拒绝了播放请求，请重新登录"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "音频文件不存在"
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        -> "不支持的音频格式"
        else -> "播放失败，请重试"
    }

    private fun buildItem(q: QueueItem, useOffline: Boolean): MediaItem {
        val md = MediaMetadata.Builder()
            .setTitle(q.title)
            .setArtist(q.artist)
            .setAlbumTitle(q.album)
            .setArtworkUri(apiProvider()?.absoluteUrl(q.coverUrl)?.let { Uri.parse(it) })
            .build()
        return MediaItem.Builder()
            .setMediaId(q.trackId.toString())
            .setUri(LyraDataSource.uriFor(q.trackId, useOffline))
            .setMediaMetadata(md)
            .build()
    }

    private fun toQueueItem(t: Track) = QueueItem(
        trackId = t.id, title = t.title, artist = t.artist, album = t.album,
        coverUrl = t.coverUrl, durationMs = t.durationMs,
    )

    private fun syncQueue(p: Player) {
        val q = ArrayList<QueueItem>(p.mediaItemCount)
        for (i in 0 until p.mediaItemCount) {
            val id = p.getMediaItemAt(i).mediaId.toLongOrNull() ?: continue
            known[id]?.let { q.add(it) }
        }
        _state.update { it.copy(queue = q, currentIndex = p.currentMediaItemIndex) }
    }

    private fun onItemChanged(p: ExoPlayer, mediaItem: MediaItem?, reason: Int) {
        val id = mediaItem?.mediaId?.toLongOrNull() ?: -1L
        if (id > 0 && mediaItem != null) {
            val q = known[id]
            val host = mediaItem.localConfiguration?.uri?.host
            // Prefer the encrypted local copy as soon as it exists.
            if (q != null && host != LyraDataSource.HOST_OFFLINE && offline.isDownloaded(id)) {
                val idx = p.currentMediaItemIndex
                if (idx >= 0 && p.currentMediaItem?.mediaId == mediaItem.mediaId) {
                    p.replaceMediaItem(idx, buildItem(q, useOffline = true))
                }
            }
            _state.update {
                it.copy(
                    currentTrackId = id,
                    title = q?.title ?: it.title,
                    artist = q?.artist ?: it.artist,
                    album = q?.album ?: it.album,
                    coverUrl = q?.coverUrl ?: it.coverUrl,
                    durationMs = q?.durationMs ?: it.durationMs,
                    currentIndex = p.currentMediaItemIndex,
                    playingOffline = host == LyraDataSource.HOST_OFFLINE,
                    positionMs = 0,
                )
            }
            onTrackStarted?.invoke(id)
            refreshProgress()
        } else {
            _state.update { it.copy(currentTrackId = -1, currentIndex = p.currentMediaItemIndex, queue = emptyList()) }
        }
        syncQueue(p)
    }

    private fun refreshProgress() {
        val p = player
        val d = p.duration
        _state.update { it.copy(positionMs = p.currentPosition.coerceAtLeast(0), durationMs = if (d > 0) d else it.durationMs) }
    }

    init {
        scope.launch {
            while (true) {
                delay(500)
                if (player.isPlaying) refreshProgress()
            }
        }
    }

    // ------------------------------------------------------------ commands

    fun playQueue(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        val p = player
        tracks.forEach { known[it.id] = toQueueItem(it) }
        val items = tracks.map { buildItem(known.getValue(it.id), offline.isDownloaded(it.id)) }
        p.shuffleModeEnabled = shuffle
        p.setMediaItems(items, startIndex.coerceIn(0, items.lastIndex), 0)
        syncQueue(p)
        p.prepare()
        p.playWhenReady = true
        if (shuffle) _state.update { it.copy(shuffle = true) }
    }

    fun jumpTo(index: Int) {
        val p = player
        if (index !in 0 until p.mediaItemCount) return
        p.seekTo(index, 0)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.playWhenReady = true
    }

    fun removeAt(index: Int) {
        val p = player
        if (index !in 0 until p.mediaItemCount) return
        p.removeMediaItem(index)
        if (p.mediaItemCount == 0) p.stop()
        syncQueue(p)
    }

    fun togglePlay() {
        val p = player
        if (p.mediaItemCount == 0) return
        if (p.isPlaying) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0, 0)
            p.play()
        }
    }

    fun pause() {
        if (player.isPlaying) player.pause()
    }

    fun next() {
        val p = player
        if (p.mediaItemCount == 0) return
        if (p.hasNextMediaItem() || p.repeatMode == Player.REPEAT_MODE_ALL) p.seekToNextMediaItem()
    }

    fun previous() {
        val p = player
        if (p.mediaItemCount == 0) return
        if (p.currentPosition > 3_000 || !p.hasPreviousMediaItem()) {
            if (p.currentPosition > 3_000) p.seekTo(0) else if (p.repeatMode == Player.REPEAT_MODE_ALL) p.seekTo(p.mediaItemCount - 1, 0)
        } else {
            p.seekToPreviousMediaItem()
        }
    }

    private fun seekTo(ms: Long) {
        player.seekTo(ms.coerceAtLeast(0))
        _state.update { it.copy(positionMs = ms.coerceAtLeast(0)) }
    }

    fun seekToFraction(fraction: Float) {
        val d = _state.value.durationMs
        if (d > 0) seekTo((d * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun setShuffle(on: Boolean) {
        player.shuffleModeEnabled = on
    }

    fun cycleRepeat() {
        val next = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        player.repeatMode = next
    }

    fun stop() {
        player.stop()
        player.clearMediaItems()
        known.clear()
        _state.value = PlayerUiState(repeatMode = player.repeatMode)
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }
}
