package com.lyra.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.lyra.music.AppContainer
import com.lyra.music.core.Lrc
import com.lyra.music.core.Track
import com.lyra.music.core.TrackDetail

private enum class Sheet { NONE, LYRICS, INFO, QUEUE }

@Composable
fun NowPlayingScreen(app: AppContainer, onClose: () -> Unit) {
    val player = app.currentPlayer ?: return
    val state by player.state.collectAsStateSafe()
    val offlineItems by app.offline.items.collectAsStateSafe()
    val progress by app.offline.progress.collectAsStateSafe()
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var retryDetail by remember { mutableIntStateOf(0) }

    val trackId = state.currentTrackId
    // Track details (lyrics / file info) are only fetched while a sheet needs them.
    val needDetail = sheet == Sheet.LYRICS || sheet == Sheet.INFO
    val detail = loadState(trackId, retryDetail, needDetail) {
        if (!needDetail || trackId <= 0) TrackDetail() else app.api!!.trackDetail(trackId)
    }

    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = 0.20f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background,
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // -------- top bar
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.ExpandMore, contentDescription = "收起播放页", modifier = Modifier.size(28.dp))
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("正在播放", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        if (state.playingOffline || offlineItems.containsKey(trackId)) "离线缓存 · 不读取硬盘" else "NAS 在线播放",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                    )
                }
                IconButton(onClick = { sheet = Sheet.QUEUE }) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "播放队列", modifier = Modifier.size(26.dp))
                }
            }

            Spacer(Modifier.height(6.dp))

            // -------- artwork
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth - 12.dp, maxHeight - 12.dp, 360.dp).coerceAtLeast(120.dp)
                Box(
                    modifier = Modifier
                        .size(side)
                        .shadow(18.dp, RoundedCornerShape(22.dp), ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.3f))
                        .clip(RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    CoverArt(url = state.coverUrl, modifier = Modifier.fillMaxSize(), corner = 22.dp, seed = trackId.toInt())
                }
            }

            Spacer(Modifier.height(10.dp))

            // -------- title row
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title.ifBlank { "未在播放" },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.artist.ifBlank { "Lyra" },
                        style = MaterialTheme.typography.bodyLarge,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (trackId > 0) {
                    HeartButton(trackId, size = 44.dp, title = state.title)
                    val isOffline = offlineItems.containsKey(trackId)
                    val downloading = progress[trackId]
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        when {
                            downloading != null -> {
                                if (downloading >= 0f) {
                                    CircularProgressIndicator(progress = { downloading }, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                                } else {
                                    CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                                }
                            }
                            isOffline -> IconButton(onClick = {
                                app.toast("已删除离线文件")
                                app.offline.delete(trackId)
                            }) {
                                Icon(Icons.Filled.DownloadDone, contentDescription = "删除离线文件", tint = accent, modifier = Modifier.size(24.dp))
                            }
                            else -> IconButton(onClick = {
                                app.download(
                                    listOf(
                                        Track(
                                            id = trackId, title = state.title, artist = state.artist, album = state.album,
                                            durationMs = state.durationMs, coverUrl = state.coverUrl,
                                        )
                                    )
                                )
                            }) {
                                Icon(Icons.Filled.Download, contentDescription = "离线下载", modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                }
            }

            // -------- progress
            val duration = state.durationMs.coerceAtLeast(1)
            val fraction = dragging ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
            Slider(
                value = fraction,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { player.seekToFraction(it) }
                    dragging = null
                },
                enabled = state.currentTrackId > 0,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    formatDuration(if (dragging != null) (duration * fraction).toLong() else state.positionMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    formatDuration(state.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // -------- transport controls
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { player.setShuffle(!state.shuffle) }) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = if (state.shuffle) "关闭随机播放" else "开启随机播放",
                        tint = if (state.shuffle) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(onClick = { player.previous() }) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "上一首", modifier = Modifier.size(34.dp))
                }
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(accent)
                        .clickable(enabled = state.currentTrackId > 0) { player.togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.isBuffering && state.isPlaying) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp, color = Color.White, modifier = Modifier.size(28.dp))
                    } else {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.isPlaying) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(38.dp),
                        )
                    }
                }
                IconButton(onClick = { player.next() }) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "下一首", modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { player.cycleRepeat() }) {
                    Icon(
                        if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = when (state.repeatMode) {
                            Player.REPEAT_MODE_ONE -> "单曲循环"
                            Player.REPEAT_MODE_ALL -> "列表循环"
                            else -> "顺序播放"
                        },
                        tint = if (state.repeatMode == Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.onSurfaceVariant else accent,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            // -------- footer actions
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                FooterAction(Icons.Filled.Lyrics, "歌词") { sheet = Sheet.LYRICS }
                FooterAction(Icons.Filled.Info, "歌曲信息") { sheet = Sheet.INFO }
                FooterAction(Icons.AutoMirrored.Filled.QueueMusic, "队列 ${state.queue.size}") { sheet = Sheet.QUEUE }
            }
        }

        if (sheet != Sheet.NONE) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { sheet = Sheet.NONE },
                sheetState = sheetState,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                when (sheet) {
                    Sheet.LYRICS -> LyricsSheet(detail, state.positionMs)
                    Sheet.INFO -> InfoSheet(detail, state, offlineItems.containsKey(trackId)) { retryDetail++ }
                    Sheet.QUEUE -> QueueSheet(app)
                    Sheet.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun FooterAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LyricsSheet(detail: LoadState<TrackDetail>, positionMs: Long) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
        Text("歌词", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        when (detail) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Err -> EmptyState("无法读取歌词", detail.message)
            is LoadState.Ok -> {
                val d = detail.data
                if (d.lyrics.isBlank()) {
                    EmptyState("暂无歌词", "将同名 .lrc 文件放在歌曲旁边，或把歌词写入音频标签后重新扫描。")
                } else if (d.lyricsSynced) {
                    val lines = remember(d.id, d.lyrics) { Lrc.parse(d.lyrics) }
                    if (lines.isEmpty()) {
                        PlainLyrics(d.lyrics)
                    } else {
                        val current = Lrc.currentIndex(lines, positionMs)
                        val listState = rememberLazyListState()
                        LaunchedEffect(current) {
                            if (current >= 0) listState.animateScrollToItem((current - 2).coerceAtLeast(0))
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth().height(360.dp),
                            contentPadding = PaddingValues(vertical = 120.dp),
                        ) {
                            itemsIndexed(lines) { index, line ->
                                val active = index == current
                                Text(
                                    line.text.ifBlank { "♪" },
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontSize = if (active) 19.sp else 16.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp, horizontal = 6.dp),
                                )
                            }
                        }
                    }
                } else {
                    PlainLyrics(d.lyrics)
                }
            }
        }
    }
}

@Composable
private fun PlainLyrics(text: String) {
    Column(
        Modifier.fillMaxWidth().height(380.dp).verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        text.lineSequence().forEach { line ->
            Text(
                line,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun InfoSheet(detail: LoadState<TrackDetail>, state: com.lyra.music.player.PlayerUiState, offline: Boolean, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
    ) {
        Text("歌曲信息", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        when (detail) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Err -> ErrorBox(detail.message, onRetry = onRetry)
            is LoadState.Ok -> {
                val d = detail.data
                GroupCard(Modifier.padding(horizontal = 0.dp)) {
                    Column {
                        InfoRow("歌名", d.title.ifBlank { state.title })
                        DividerLine()
                        InfoRow("歌手", d.artist.ifBlank { state.artist })
                        DividerLine()
                        InfoRow("专辑", d.album.ifBlank { "—" })
                        DividerLine()
                        InfoRow("风格", d.genre.ifBlank { "—" })
                        if (d.year > 0) {
                            DividerLine()
                            InfoRow("年份", d.year.toString())
                        }
                        DividerLine()
                        InfoRow("时长", formatDuration(d.durationMs))
                    }
                }
                Spacer(Modifier.height(12.dp))
                GroupCard(Modifier.padding(horizontal = 0.dp)) {
                    Column {
                        InfoRow("格式", listOf(d.format, d.codec).filter { it.isNotBlank() }.joinToString(" / ").ifBlank { "—" })
                        if (d.bitrate > 0) {
                            DividerLine()
                            InfoRow("码率", "${d.bitrate} kbps")
                        }
                        if (d.sampleRate > 0) {
                            DividerLine()
                            InfoRow("采样率", "${d.sampleRate} Hz" + if (d.bitDepth > 0) " · ${d.bitDepth} bit" else "")
                        }
                        if (d.channels > 0) {
                            DividerLine()
                            InfoRow("声道", if (d.channels == 2) "立体声" else "${d.channels} 声道")
                        }
                        DividerLine()
                        InfoRow("文件大小", formatBytes(d.fileSize))
                        if (d.needsTranscode) {
                            DividerLine()
                            InfoRow("播放方式", "服务器实时转码（FLAC/MP3）")
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                GroupCard(Modifier.padding(horizontal = 0.dp)) {
                    Column {
                        InfoRow("当前音源", if (offline) "手机本地离线缓存（AES-256 加密）" else "NAS 在线播放")
                        DividerLine()
                        InfoRow("音乐库路径", d.filePath.ifBlank { "—" })
                        DividerLine()
                        InfoRow("NAS 存储位置", d.absolutePath.ifBlank { "—" })
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "提示：经常听的歌曲可点击播放页的下载按钮保存到手机；NAS 端开启固态热缓存后，重复播放会直接读取固态缓存，避免唤醒机械硬盘。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun QueueSheet(app: AppContainer) {
    val player = app.currentPlayer ?: return
    val state by player.state.collectAsStateSafe()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("播放队列", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text(
                "${state.queue.size} 首",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (state.queue.isEmpty()) {
            EmptyState("队列是空的", "去资料库挑一首歌开始播放吧。")
        } else {
            LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                itemsIndexed(state.queue, key = { index, item -> "$index-${item.trackId}" }) { index, item ->
                    val current = index == state.currentIndex
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { player.jumpTo(index) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverArt(url = item.coverUrl, modifier = Modifier.size(44.dp), corner = 8.dp, seed = item.trackId.toInt())
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                item.artist.ifBlank { "未知歌手" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(formatDuration(item.durationMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { player.removeAt(index) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "从队列移除", modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
