package com.lyra.music.ui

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lyra.music.AppContainer
import com.lyra.music.core.Album
import com.lyra.music.core.Artist
import com.lyra.music.core.FavoriteCategory
import com.lyra.music.core.Folder
import com.lyra.music.core.User
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    app: AppContainer,
    user: User,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAlbum: (Album) -> Unit,
    onOpenFolder: (Folder) -> Unit,
    onOpenArtist: (Artist) -> Unit,
) {
    val version by app.dataVersion.collectAsStateSafe()
    val offlineItems by app.offline.items.collectAsStateSafe()
    val themeMode by app.themeMode.collectAsStateSafe()
    val wifiOnly by app.wifiOnly.collectAsStateSafe()
    val categories by app.favoriteCategories.collectAsStateSafe()
    var retry by remember { mutableIntStateOf(0) }
    var confirmLogout by remember { mutableStateOf(false) }
    val meState = loadState(version, retry) { app.api!!.profile() }
    val offlineSize = offlineItems.values.sumOf { it.bytes }
    val scope = rememberCoroutineScope()

    var filter by remember { mutableStateOf<FavFilter>(FavFilter.All) }
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FavoriteCategory?>(null) }
    var deleteTarget by remember { mutableStateOf<FavoriteCategory?>(null) }
    var pickTarget by remember { mutableStateOf<FavPick?>(null) }
    val def = defaultCategory(categories)
    val defName = def?.name ?: DEFAULT_CATEGORY_NAME
    val customCats = customCategories(categories)
    // A category that disappeared (e.g. deleted elsewhere) silently falls back to "全部".
    val currentFilter = filter
    val activeFilter = if (currentFilter is FavFilter.Category && customCats.none { it.id == currentFilter.id }) FavFilter.All else filter
    val activeCategory = (activeFilter as? FavFilter.Category)?.let { f -> customCats.firstOrNull { it.id == f.id } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item { LargeTitle("我的") }
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(user.displayName.ifBlank { user.username }, user.avatarHue, 60.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                user.displayName.ifBlank { user.username },
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(8.dp))
                            Pill(if (user.isAdmin) "管理员" else "成员", if (user.isAdmin) Accent else MaterialTheme.colorScheme.tertiary)
                        }
                        Text("@${user.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (user.bio.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(user.bio, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item {
            val stats = (meState as? LoadState.Ok)?.data?.stats
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ProfileStat("收藏", stats?.favorites?.toString() ?: "—", Modifier.weight(1f))
                ProfileStat("播放次数", stats?.plays?.toString() ?: "—", Modifier.weight(1f))
                ProfileStat("离线歌曲", offlineItems.size.toString(), Modifier.weight(1f))
            }
        }

        // ------------------------------------------------------------ favorites hub
        when (val s = meState) {
            is LoadState.Loading -> item { LoadingBox() }
            is LoadState.Err -> item { ErrorBox(s.message, onRetry = { retry++ }) }
            is LoadState.Ok -> {
                val profile = s.data
                item { SectionHeader("我的收藏", action = "新建分类", onAction = { showCreate = true }) }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item {
                            FilterChip(
                                selected = activeFilter == FavFilter.All,
                                onClick = { filter = FavFilter.All },
                                label = { Text("全部") },
                            )
                        }
                        item {
                            FilterChip(
                                selected = activeFilter == FavFilter.Default,
                                onClick = { filter = FavFilter.Default },
                                label = { Text("$defName · ${def?.itemCount ?: 0}") },
                            )
                        }
                        items(customCats, key = { it.id }) { cat ->
                            FilterChip(
                                selected = activeFilter == FavFilter.Category(cat.id),
                                onClick = { filter = FavFilter.Category(cat.id) },
                                label = { Text("${cat.name} · ${cat.itemCount}") },
                            )
                        }
                    }
                }
                if (activeCategory != null) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "「${activeCategory.name}」分类",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { renameTarget = activeCategory }) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("重命名")
                            }
                            TextButton(onClick = { deleteTarget = activeCategory }) {
                                Text("删除分类", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                val favTracks = profile.tracks.filter { matchesFavFilter(it.categoryId, activeFilter) }
                val favAlbums = profile.albums.filter { matchesFavFilter(it.categoryId, activeFilter) }
                val favFolders = profile.folders.filter { matchesFavFilter(it.categoryId, activeFilter) }
                val totalFav = profile.tracks.size + profile.albums.size + profile.folders.size
                if (totalFav == 0) {
                    item { EmptyState("还没有收藏", "点歌曲、专辑或文件夹上的收藏按钮，选一个收藏夹，就会出现在这里。") }
                } else if (favTracks.isEmpty() && favAlbums.isEmpty() && favFolders.isEmpty()) {
                    item {
                        EmptyState(
                            "「${activeCategory?.name ?: defName}」里还没有内容",
                            "切到「全部」或「$defName」，点击收藏内容右侧的标签按钮即可移入这里。",
                        )
                    }
                }
                if (favTracks.isNotEmpty()) {
                    item { SectionHeader("收藏的歌曲（${favTracks.size}）", action = "播放全部", onAction = { app.playTracks(favTracks, 0) }) }
                    itemsIndexed(favTracks, key = { _, t -> "t${t.id}" }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = { app.playTracks(favTracks, index) },
                            onCategorize = { pickTarget = FavPick("track", track.id, track.title, track.categoryId) },
                        )
                    }
                }
                if (favAlbums.isNotEmpty()) {
                    item { SectionHeader("收藏的专辑（${favAlbums.size}）") }
                    items(favAlbums, key = { "a${it.id}" }) { album ->
                        FavoriteRow(
                            coverUrl = album.coverUrl,
                            seed = album.id.toInt(),
                            corner = 10.dp,
                            title = album.title,
                            subtitle = "${album.albumArtist.ifBlank { "未知歌手" }} · ${album.trackCount} 首",
                            categoryName = categoryDisplayName(categories, album.categoryId),
                            onClick = { onOpenAlbum(album) },
                            onCategorize = { pickTarget = FavPick("album", album.id, album.title, album.categoryId) },
                            onUnfavorite = {
                                app.toggleAlbumFavorite(album.id)
                                app.toast("已取消收藏专辑")
                            },
                            unfavoriteLabel = "取消收藏专辑",
                        )
                    }
                }
                if (favFolders.isNotEmpty()) {
                    item { SectionHeader("收藏的文件夹（${favFolders.size}）") }
                    items(favFolders, key = { "f${it.id}" }) { folder ->
                        FavoriteRow(
                            coverUrl = folder.coverUrl,
                            seed = folder.id.toInt() + 3,
                            corner = 12.dp,
                            title = folder.name,
                            subtitle = "文件夹 · ${folder.totalCount} 首",
                            categoryName = categoryDisplayName(categories, folder.categoryId),
                            onClick = { onOpenFolder(folder) },
                            onCategorize = { pickTarget = FavPick("folder", folder.id, folder.name, folder.categoryId) },
                            onUnfavorite = {
                                app.toggleFolderFavorite(folder.id)
                                app.toast("已取消收藏文件夹")
                            },
                            unfavoriteLabel = "取消收藏文件夹",
                        )
                    }
                }
                if (activeFilter == FavFilter.All && profile.artists.isNotEmpty()) {
                    item { SectionHeader("收藏的歌手（${profile.artists.size}）") }
                    items(profile.artists, key = { "ar${it.id}" }) { artist ->
                        ArtistRow(artist, onClick = { onOpenArtist(artist) })
                    }
                }
            }
        }

        item { SectionHeader("音乐与存储") }
        item {
            GroupCard {
                Column {
                    NavRow(
                        icon = Icons.Filled.CloudDownload,
                        title = "离线下载",
                        subtitle = if (offlineItems.isEmpty()) "还没有离线歌曲" else "${offlineItems.size} 首 · 占用 ${formatBytes(offlineSize)}",
                        onClick = onOpenDownloads,
                    )
                    DividerLine()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("仅 Wi-Fi 下载", style = MaterialTheme.typography.bodyLarge)
                            Text("避免使用移动流量下载歌曲", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = wifiOnly, onCheckedChange = { app.setWifiOnly(it) })
                    }
                }
            }
        }

        item { SectionHeader("外观") }
        item {
            GroupCard {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.DarkMode,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("主题", style = MaterialTheme.typography.bodyLarge)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色").forEach { (mode, label) ->
                            FilterChip(selected = themeMode == mode, onClick = { app.setThemeMode(mode) }, label = { Text(label) })
                        }
                    }
                }
            }
        }

        item { SectionHeader("设置") }
        item {
            GroupCard {
                Column {
                    NavRow(
                        icon = Icons.Filled.Tune,
                        title = "音乐库与缓存设置",
                        subtitle = if (user.isAdmin) "音乐库位置、固态热缓存、预取" else "服务器地址与加密信息",
                        onClick = onOpenSettings,
                    )
                }
            }
        }

        item {
            TextButton(
                onClick = { confirmLogout = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("退出登录", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录？") },
            text = { Text("退出后需要重新输入密码登录。已下载的离线歌曲仍会保留在手机中。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    app.logout()
                }) { Text("退出", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }

    if (showCreate) {
        CategoryNameDialog(
            title = "新建收藏分类",
            confirmLabel = "创建",
            onDismiss = { showCreate = false },
            onSubmit = { name -> app.createCategory(name) },
        )
    }

    renameTarget?.let { cat ->
        CategoryNameDialog(
            title = "重命名分类",
            confirmLabel = "保存",
            initial = cat.name,
            onDismiss = { renameTarget = null },
            onSubmit = { name -> app.renameCategory(cat.id, name) },
        )
    }

    deleteTarget?.let { cat ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除分类？") },
            text = { Text("确定删除分类「${cat.name}」吗？分类里的 ${cat.itemCount} 项收藏不会被删除，只会回到「$defName」。") },
            confirmButton = {
                TextButton(onClick = {
                    val id = cat.id
                    deleteTarget = null
                    if ((filter as? FavFilter.Category)?.id == id) filter = FavFilter.All
                    scope.launch {
                        try {
                            app.deleteCategory(id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            app.toast(AppContainer.describeError(e))
                        }
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }

    pickTarget?.let { pick ->
        CategoryPickerDialog(
            pick = pick,
            categories = categories,
            onDismiss = { pickTarget = null },
            onAssign = { catId -> app.assignFavoriteCategory(pick.kind, pick.refId, catId) },
            onCreate = { name -> app.createCategory(name) },
        )
    }
}

@Composable
private fun ProfileStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(1.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
