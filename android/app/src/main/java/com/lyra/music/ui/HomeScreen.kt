package com.lyra.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyra.music.AppContainer
import com.lyra.music.SessionState
import com.lyra.music.core.Album
import com.lyra.music.core.HomeResponse
import com.lyra.music.core.Track
import com.lyra.music.core.User
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    app: AppContainer,
    user: User,
    onOpenAlbum: (Album) -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val version by app.dataVersion.collectAsStateSafe()
    var retry by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    val state = loadState(version, retry, tick) { (app.session.value as SessionState.LoggedIn).api.home() }
    val scope = rememberCoroutineScope()
    var roaming by remember { mutableStateOf(false) }

    // Refresh periodically only while a library scan is running.
    val scanning = (state as? LoadState.Ok)?.data?.scan?.running == true
    LaunchedEffect(scanning) {
        while (scanning) {
            kotlinx.coroutines.delay(1500)
            tick++
        }
    }

    fun roam() {
        if (roaming) return
        roaming = true
        scope.launch {
            try {
                val api = (app.session.value as? SessionState.LoggedIn)?.api
                val res = api?.roam(30)
                val tracks = res?.tracks.orEmpty()
                if (tracks.isEmpty()) app.toast("音乐库为空，先去添加歌曲吧") else app.playTracks(tracks, 0, shuffle = false)
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                roaming = false
            }
        }
    }

    when (val s = state) {
        is LoadState.Loading -> Column { LargeTitle("首页"); LoadingBox() }
        is LoadState.Err -> Column { LargeTitle("首页"); ErrorBox(s.message, onRetry = { retry++ }) }
        is LoadState.Ok -> HomeContent(app, user, s.data, roaming, ::roam, onOpenAlbum, onOpenLibrary) { retry++ }
    }
}

@Composable
private fun HomeContent(
    app: AppContainer,
    user: User,
    data: HomeResponse,
    roaming: Boolean,
    onRoam: () -> Unit,
    onOpenAlbum: (Album) -> Unit,
    onOpenLibrary: () -> Unit,
    onRefresh: () -> Unit,
) {
    val greeting = when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
        in 5..10 -> "早上好"
        in 11..13 -> "中午好"
        in 14..17 -> "下午好"
        else -> "晚上好"
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    LargeTitle("首页", "$greeting，${user.displayName.ifBlank { user.username }}")
                }
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "刷新") }
            }
        }

        if (data.scan.running) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("正在扫描音乐库…", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        val progress = if (data.scan.total > 0) data.scan.processed.toFloat() / data.scan.total else 0f
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "${data.scan.processed} / ${data.scan.total} 个文件",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (data.stats.tracks == 0 && !data.scan.running) {
            item {
                EmptyState(
                    title = "音乐库还是空的",
                    subtitle = "在 NAS 网页端打开「设置 › 音乐库位置」，添加存放音乐的目录并扫描，完成后这里就会出现你的音乐。",
                )
            }
        } else {
            item { StatsRow(data) }
            item { RoamCard(roaming, onRoam, data.stats.tracks) }

            if (data.recent.isNotEmpty()) {
                item {
                    SectionHeader("最近播放", action = "播放全部", onAction = { app.playTracks(data.recent, 0) })
                }
                item { TrackCarousel(app, data.recent) }
            }

            if (data.favorites.isNotEmpty()) {
                item {
                    SectionHeader("我的收藏", action = "播放全部", onAction = { app.playTracks(data.favorites, 0) })
                }
                item { TrackCarousel(app, data.favorites) }
            } else if (data.stats.tracks > 0) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("收藏你喜欢的歌曲", style = MaterialTheme.typography.titleSmall)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "点击歌曲右侧的 ♥ 即可收藏，收藏会自动出现在这里，也可以离线下载到手机。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = onOpenLibrary) { Text("去听歌") }
                        }
                    }
                }
            }

            if (data.favoriteAlbums.isNotEmpty()) {
                item { SectionHeader("收藏的专辑") }
                item { AlbumCarousel(data.favoriteAlbums, onOpenAlbum) }
            }
            if (data.recentAlbums.isNotEmpty()) {
                item { SectionHeader("最近专辑") }
                item { AlbumCarousel(data.recentAlbums, onOpenAlbum) }
            }
        }
    }
}

@Composable
private fun StatsRow(data: HomeResponse) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StatCard("歌曲", formatCount(data.stats.tracks), Modifier.weight(1f))
        StatCard("专辑", formatCount(data.stats.albums), Modifier.weight(1f))
        StatCard("歌手", formatCount(data.stats.artists), Modifier.weight(1f))
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(1.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RoamCard(roaming: Boolean, onRoam: () -> Unit, trackCount: Int) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(20.dp)).clickable(enabled = !roaming, onClick = onRoam),
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier
                .background(Brush.linearGradient(listOf(Color(0xFFE8552F), Color(0xFFF0803C), Color(0xFFFFA45C))))
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("漫游", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (roaming) "正在挑选歌曲…" else if (trackCount == 0) "音乐库有歌曲后即可漫游" else "从 $trackCount 首歌里挑选 30 首，避开最近听过的",
                    color = Color.White.copy(alpha = 0.92f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "开始漫游", tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun TrackCarousel(app: AppContainer, tracks: List<Track>) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
            Column(
                modifier = Modifier.width(132.dp).clip(RoundedCornerShape(14.dp)).clickable { app.playTracks(tracks, index) },
            ) {
                Box {
                    CoverArt(url = track.coverUrl, modifier = Modifier.size(132.dp), corner = 14.dp, seed = track.id.toInt())
                    if (track.needsTranscode) {
                        Pill("转码", Color.White, Modifier.align(Alignment.TopStart).padding(8.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(track.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    track.artist.ifBlank { "未知歌手" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AlbumCarousel(albums: List<Album>, onOpenAlbum: (Album) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(albums, key = { it.id }) { album ->
            AlbumCard(album, onClick = { onOpenAlbum(album) }, modifier = Modifier.width(140.dp))
        }
    }
}
