package com.lyra.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.lyra.music.AppContainer
import com.lyra.music.core.Album
import com.lyra.music.core.Artist
import com.lyra.music.core.Folder
import com.lyra.music.core.FolderDetail
import com.lyra.music.core.Genre
import com.lyra.music.core.SearchResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ folder

/** Shared folder view: sub-folder grid + direct tracks, with whole-folder play & download. */
@Composable
fun FolderBody(
    app: AppContainer,
    detail: FolderDetail,
    scope: CoroutineScope,
    onOpenFolder: (Folder) -> Unit,
    root: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    val folder = detail.folder
    val children = detail.children
    val tracks = detail.tracks
    var busy by remember { mutableStateOf(false) }
    val favoriteFolders by app.favoriteFolders.collectAsStateSafe()
    val isFavorite = folder.id in favoriteFolders

    fun fetchFolderTracks(shuffle: Boolean, download: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val all = app.api?.folderTracks(folder.id)?.tracks.orEmpty()
                if (download) {
                    if (all.isEmpty()) app.toast("这个文件夹里没有歌曲") else app.download(all)
                } else {
                    if (all.isEmpty()) app.toast("这个文件夹里没有歌曲") else app.playTracks(all, 0, shuffle)
                }
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                busy = false
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (header != null) {
            item(span = { GridItemSpan(maxLineSpan) }) { header() }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                if (!root || header == null) {
                    Text(
                        folder.name,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    buildString {
                        append("${folder.totalCount} 首歌曲")
                        if (folder.childCount > 0) append(" · ${folder.childCount} 个子文件夹")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                PlayShuffleRow(
                    onPlay = { fetchFolderTracks(shuffle = false, download = false) },
                    onShuffle = { fetchFolderTracks(shuffle = true, download = false) },
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { fetchFolderTracks(shuffle = false, download = true) }, enabled = !busy) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("离线下载整个文件夹")
                    }
                    if (!root) {
                        TextButton(onClick = {
                            if (isFavorite) {
                                app.toggleFolderFavorite(folder.id)
                                app.toast("已取消收藏文件夹")
                            } else {
                                // Opens the "收藏到分类" picker; the toast names the chosen folder.
                                app.favoriteFolder(folder.id, folder.name)
                            }
                        }) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = null,
                                tint = if (isFavorite) Accent else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isFavorite) "已收藏文件夹" else "收藏整个文件夹")
                        }
                    }
                }
            }
        }
        if (children.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("子文件夹", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            items(children, key = { it.id }) { child ->
                FolderTile(child, onClick = { onOpenFolder(child) })
            }
        }
        if (tracks.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (root) "根目录歌曲" else "本文件夹歌曲",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            itemsIndexed(tracks, key = { _, t -> t.id }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, track ->
                TrackRow(
                    track = track,
                    onClick = { app.playTracks(tracks, index) },
                    showCover = false,
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            }
        }
        if (children.isEmpty() && tracks.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState("文件夹是空的", "这里没有歌曲或子文件夹。")
            }
        }
    }
}

@Composable
fun FolderScreen(app: AppContainer, folderId: Long, onOpenFolder: (Folder) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(folderId, retry) { app.api!!.folder(folderId) }
    val scope = rememberCoroutineScope()
    when (state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Err -> ErrorBox(state.message, onRetry = { retry++ })
        is LoadState.Ok -> {
            val detail = state.data
            FolderBody(
                app = app,
                detail = detail,
                scope = scope,
                onOpenFolder = onOpenFolder,
                root = detail.breadcrumbs.size <= 1,
                header = {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        detail.breadcrumbs.forEachIndexed { index, crumb ->
                            val last = index == detail.breadcrumbs.lastIndex
                            Text(
                                crumb.name,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (last) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable(enabled = !last) { onOpenFolder(Folder(id = crumb.id, name = crumb.name)) }
                                    .padding(vertical = 6.dp, horizontal = 2.dp),
                            )
                            if (!last) {
                                Text(" › ", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                },
            )
        }
    }
}

// ------------------------------------------------------------------ album

@Composable
fun AlbumDetailScreen(app: AppContainer, albumId: Long) {
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(albumId, retry) { app.api!!.album(albumId) }
    when (val s = state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Err -> ErrorBox(s.message, onRetry = { retry++ })
        is LoadState.Ok -> {
            val album = s.data.album
            val tracks = s.data.tracks
            val favoriteAlbums by app.favoriteAlbums.collectAsStateSafe()
            val isFavorite = album.id in favoriteAlbums
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                item {
                    DetailHero(
                        coverUrl = album.coverUrl,
                        seed = album.id.toInt(),
                        title = album.title,
                        subtitle = album.albumArtist.ifBlank { "未知歌手" },
                        meta = buildString {
                            if (album.year > 0) append("${album.year} 年 · ")
                            append("${album.trackCount} 首 · ${formatDuration(album.durationMs)}")
                        },
                    )
                }
                item {
                    PlayShuffleRow(
                        onPlay = { app.playTracks(tracks, 0, shuffle = false) },
                        onShuffle = { app.playTracks(tracks, 0, shuffle = true) },
                    )
                }
                item {
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            if (isFavorite) {
                                app.toggleAlbumFavorite(album.id)
                                app.toast("已取消收藏专辑")
                            } else {
                                // Opens the "收藏到分类" picker; the toast names the chosen folder.
                                app.favoriteAlbum(album.id, album.title)
                            }
                        }) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = null,
                                tint = if (isFavorite) Accent else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isFavorite) "已收藏专辑" else "收藏整张专辑")
                        }
                        TextButton(onClick = { app.download(tracks) }, enabled = tracks.isNotEmpty()) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("下载整张专辑")
                        }
                    }
                }
                itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "${track.trackNo.takeIf { it > 0 } ?: (index + 1)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(34.dp).padding(start = 14.dp),
                        )
                        TrackRow(
                            track = track,
                            onClick = { app.playTracks(tracks, index) },
                            showCover = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ artist

@Composable
fun ArtistDetailScreen(app: AppContainer, artistId: Long, onOpenAlbum: (Album) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(artistId, retry) { app.api!!.artist(artistId) }
    when (val s = state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Err -> ErrorBox(s.message, onRetry = { retry++ })
        is LoadState.Ok -> {
            val artist = s.data.artist
            val albums = s.data.albums
            val tracks = s.data.tracks
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                item {
                    DetailHero(
                        coverUrl = artist.coverUrl,
                        seed = artist.id.toInt(),
                        title = artist.name,
                        subtitle = "歌手",
                        meta = "${artist.albumCount} 张专辑 · ${artist.trackCount} 首歌",
                    )
                }
                item {
                    PlayShuffleRow(
                        onPlay = { app.playTracks(tracks, 0, shuffle = false) },
                        onShuffle = { app.playTracks(tracks, 0, shuffle = true) },
                    )
                }
                if (albums.isNotEmpty()) {
                    item { SectionHeader("专辑") }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(albums, key = { it.id }) { album ->
                                AlbumCard(album, onClick = { onOpenAlbum(album) }, modifier = Modifier.width(140.dp))
                            }
                        }
                    }
                }
                if (tracks.isNotEmpty()) {
                    item { SectionHeader("全部歌曲（${tracks.size}）", action = "随机播放", onAction = { app.playTracks(tracks, 0, shuffle = true) }) }
                    itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                        TrackRow(track = track, onClick = { app.playTracks(tracks, index) }, showCover = false)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ genre

@Composable
fun GenreDetailScreen(app: AppContainer, genreId: Long) {
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(genreId, retry) { app.api!!.genre(genreId) }
    when (val s = state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Err -> ErrorBox(s.message, onRetry = { retry++ })
        is LoadState.Ok -> {
            val genre = s.data.genre
            val tracks = s.data.tracks
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                item {
                    DetailHero(
                        coverUrl = genre.coverUrl,
                        seed = genre.id.toInt() + 7,
                        title = genre.name,
                        subtitle = "风格",
                        meta = "${genre.trackCount} 首歌",
                    )
                }
                item {
                    PlayShuffleRow(
                        onPlay = { app.playTracks(tracks, 0, shuffle = false) },
                        onShuffle = { app.playTracks(tracks, 0, shuffle = true) },
                    )
                }
                itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                    TrackRow(track = track, onClick = { app.playTracks(tracks, index) }, showCover = false)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ search

@Composable
fun SearchScreen(
    app: AppContainer,
    onOpenAlbum: (Album) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    onOpenGenre: (Genre) -> Unit,
    onOpenFolder: (Folder) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<SearchResponse?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(query, reload) {
        val q = query.trim()
        if (q.isEmpty()) {
            result = null
            error = null
            loading = false
            return@LaunchedEffect
        }
        delay(280) // debounce typing
        loading = true
        error = null
        try {
            result = app.api!!.search(q)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = AppContainer.describeError(e)
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        LargeTitle("搜索")
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("歌曲、专辑、歌手、风格或文件夹") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "清空") }
                }
            },
            singleLine = true,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { reload++ }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        )

        val res = result
        val err = error
        when {
            query.isBlank() -> EmptyState("搜索你的音乐", "输入歌名、歌手或专辑名，结果会实时显示。")
            loading && res == null -> LoadingBox()
            err != null -> ErrorBox(err, onRetry = { reload++ })
            res != null && res.tracks.isEmpty() && res.albums.isEmpty() && res.artists.isEmpty() && res.genres.isEmpty() && res.folders.isEmpty() ->
                EmptyState("没有找到「${query.trim()}」", "换个关键词试试，或检查音乐库是否已扫描。")
            res != null -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                if (res.tracks.isNotEmpty()) {
                    item { SectionHeader("歌曲", action = "播放全部", onAction = { app.playTracks(res.tracks, 0) }) }
                    itemsIndexed(res.tracks, key = { _, t -> t.id }) { index, track ->
                        TrackRow(track = track, onClick = { app.playTracks(res.tracks, index) })
                    }
                }
                if (res.albums.isNotEmpty()) {
                    item { SectionHeader("专辑") }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(res.albums, key = { it.id }) { album ->
                                AlbumCard(album, onClick = { onOpenAlbum(album) }, modifier = Modifier.width(140.dp))
                            }
                        }
                    }
                }
                if (res.artists.isNotEmpty()) {
                    item { SectionHeader("歌手") }
                    items(res.artists, key = { "a${it.id}" }) { artist -> ArtistRow(artist, onClick = { onOpenArtist(artist) }) }
                }
                if (res.genres.isNotEmpty()) {
                    item { SectionHeader("风格") }
                    items(res.genres, key = { "g${it.id}" }) { genre -> GenreRow(genre, onClick = { onOpenGenre(genre) }) }
                }
                if (res.folders.isNotEmpty()) {
                    item { SectionHeader("文件夹") }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(res.folders, key = { "f${it.id}" }) { folder ->
                                FolderTile(folder, onClick = { onOpenFolder(folder) }, modifier = Modifier.width(140.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
