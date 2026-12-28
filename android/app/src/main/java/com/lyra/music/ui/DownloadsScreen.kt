package com.lyra.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyra.music.AppContainer
import com.lyra.music.core.Track
import kotlinx.coroutines.launch

@Composable
fun DownloadsScreen(app: AppContainer) {
    val items by app.offline.items.collectAsStateSafe()
    val progress by app.offline.progress.collectAsStateSafe()
    val wifiOnly by app.wifiOnly.collectAsStateSafe()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    val list = remember(items) { items.values.sortedByDescending { it.downloadedAt } }
    val totalBytes = list.sumOf { it.bytes }
    val active = progress.isNotEmpty()
    val activeFraction = if (active) progress.values.map { if (it < 0f) 0.5f else it }.average().toFloat() else 0f

    // Offline entries can be played without touching the server.
    val tracks = remember(list) {
        list.map {
            Track(
                id = it.id, title = it.title, artist = it.artist, album = it.album,
                durationMs = it.durationMs, format = it.format, coverUrl = it.coverUrl, fileSize = it.bytes,
            )
        }
    }

    fun downloadFavorites() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val favs = app.api?.profile()?.tracks.orEmpty()
                if (favs.isEmpty()) app.toast("还没有收藏歌曲") else app.download(favs)
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                busy = false
            }
        }
    }

    fun downloadRecent() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val recent = app.api?.home()?.recent.orEmpty()
                if (recent.isEmpty()) app.toast("还没有最近播放记录") else app.download(recent)
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                busy = false
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item { LargeTitle("离线下载", "AES-256 加密保存在手机本地，播放时不访问 NAS") }
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("${list.size} 首歌曲", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("占用 ${formatBytes(totalBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("仅 Wi-Fi 下载", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = wifiOnly, onCheckedChange = { app.setWifiOnly(it) })
                    }
                    if (active) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(progress = { activeFraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text("正在下载 ${progress.size} 首歌曲…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onClick = { downloadFavorites() }, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Favorite, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("下载收藏", maxLines = 1)
                        }
                        FilledTonalButton(onClick = { downloadRecent() }, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("下载最近播放", maxLines = 1)
                        }
                    }
                }
            }
        }

        if (list.isEmpty()) {
            item {
                EmptyState(
                    title = "还没有离线歌曲",
                    subtitle = "在播放页点击下载按钮，或在专辑、文件夹页选择下载整张专辑。下载的歌曲会加密保存在手机里，地铁上、飞行中也能听，而且完全不会读取 NAS 的机械硬盘。",
                )
            }
        } else {
            item {
                SectionHeader("已下载歌曲", action = "播放全部", onAction = { app.playTracks(tracks, 0) })
            }
            itemsIndexed(list, key = { _, it -> it.id }) { index, item ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { app.playTracks(tracks, index) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArt(url = item.coverUrl, modifier = Modifier.size(48.dp), corner = 9.dp, seed = item.id.toInt())
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${item.artist.ifBlank { "未知歌手" }} · ${formatBytes(item.bytes)} · ${item.format.ifBlank { "音频" }.uppercase()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { app.offline.delete(item.id) }) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = "删除离线文件", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                    }
                }
            }
            item {
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("清空全部离线歌曲", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部离线歌曲？") },
            text = { Text("将删除手机中已加密保存的 ${list.size} 首歌曲（${formatBytes(totalBytes)}），此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    app.offline.clearAll()
                    app.toast("已清空离线歌曲")
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}
