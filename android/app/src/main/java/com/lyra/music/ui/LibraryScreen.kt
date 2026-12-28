package com.lyra.music.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import com.lyra.music.core.Folder
import com.lyra.music.core.Genre
import com.lyra.music.core.Track
import kotlinx.coroutines.launch

private val LIB_TABS = listOf("歌曲", "专辑", "歌手", "风格", "文件夹")

@Composable
fun LibraryScreen(
    app: AppContainer,
    onOpenAlbum: (Album) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    onOpenGenre: (Genre) -> Unit,
    onOpenFolder: (Folder) -> Unit,
    onOpenSearch: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f)) { LargeTitle("资料库") }
        }
        PrimaryTabRow(
            selectedTabIndex = tab,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            LIB_TABS.forEachIndexed { index, title ->
                Tab(
                    selected = tab == index,
                    onClick = { tab = index },
                    text = { Text(title, fontWeight = if (tab == index) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1) },
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> SongsTab(app)
                1 -> AlbumsTab(app, onOpenAlbum)
                2 -> ArtistsTab(app, onOpenArtist)
                3 -> GenresTab(app, onOpenGenre)
                else -> FoldersTab(app, onOpenFolder)
            }
        }
    }
}

// ------------------------------------------------------------------ songs

private val SONG_SORTS = listOf("" to "标题", "artist" to "歌手", "album" to "专辑", "added" to "最近添加")

@Composable
private fun SongsTab(app: AppContainer) {
    val scope = rememberCoroutineScope()
    var sort by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(sort, reloadKey) {
        loading = true
        error = null
        try {
            val page = app.api!!.tracks(sort = sort, limit = 200, offset = 0)
            tracks = page.tracks
            total = page.total
        } catch (e: Exception) {
            error = AppContainer.describeError(e)
        } finally {
            loading = false
        }
    }

    val listState = rememberLazyListState()
    val shouldLoadMore by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 6 && tracks.size < total
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && !loadingMore && !loading) {
            loadingMore = true
            try {
                val page = app.api!!.tracks(sort = sort, limit = 200, offset = tracks.size)
                if (page.tracks.isNotEmpty()) {
                    tracks = tracks + page.tracks
                    total = page.total
                }
            } catch (_: Exception) {
            } finally {
                loadingMore = false
            }
        }
    }

    fun playAll(shuffle: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val all = app.api?.fetchAllTracks(sort).orEmpty()
                if (all.isEmpty()) app.toast("音乐库为空") else app.playTracks(all, 0, shuffle)
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                busy = false
            }
        }
    }

    when {
        loading && tracks.isEmpty() -> LoadingBox()
        error != null && tracks.isEmpty() -> ErrorBox(error!!, onRetry = { reloadKey++ })
        tracks.isEmpty() -> EmptyState("还没有歌曲", "在 NAS 网页端「设置 › 音乐库位置」添加目录并扫描后，歌曲会出现在这里。")
        else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SONG_SORTS.forEach { (value, label) ->
                        FilterChip(selected = sort == value, onClick = { sort = value }, label = { Text(label) })
                    }
                }
            }
            item {
                PlayShuffleRow(
                    onPlay = { playAll(false) },
                    onShuffle = { playAll(true) },
                    playLabel = if (total > 0) "播放全部（$total）" else "播放全部",
                )
            }
            itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                TrackRow(
                    track = track,
                    onClick = { app.playTracks(tracks, index, shuffle = false) },
                    trailingText = artistLine(track.artist, track.album),
                )
            }
            if (tracks.size < total) {
                item { LoadingBox() }
            }
        }
    }
}

// ------------------------------------------------------------------ albums

private val ALBUM_SORTS = listOf("" to "最近添加", "title" to "标题", "artist" to "歌手", "year" to "年份")

@Composable
private fun AlbumsTab(app: AppContainer, onOpenAlbum: (Album) -> Unit) {
    var sort by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(sort, retry) { app.api!!.albums(sort) }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ALBUM_SORTS.forEach { (value, label) ->
                FilterChip(selected = sort == value, onClick = { sort = value }, label = { Text(label) })
            }
        }
        when (state) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Err -> ErrorBox(state.message, onRetry = { retry++ })
            is LoadState.Ok -> {
                val albums = state.data.albums
                if (albums.isEmpty()) EmptyState("还没有专辑", "扫描音乐库后，带有专辑信息的歌曲会自动归类。")
                else LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    items(albums, key = { it.id }) { album ->
                        AlbumCard(album, onClick = { onOpenAlbum(album) })
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ artists

@Composable
private fun ArtistsTab(app: AppContainer, onOpenArtist: (Artist) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(retry) { app.api!!.artists() }
    when (state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Err -> ErrorBox(state.message, onRetry = { retry++ })
        is LoadState.Ok -> {
            val artists = state.data.artists
            if (artists.isEmpty()) EmptyState("还没有歌手", "歌曲的歌手标签会自动归类到这里。")
            else LazyColumn(contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp)) {
                items(artists, key = { it.id }) { artist -> ArtistRow(artist, onClick = { onOpenArtist(artist) }) }
            }
        }
    }
}

// ------------------------------------------------------------------ genres

@Composable
private fun GenresTab(app: AppContainer, onOpenGenre: (Genre) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(retry) { app.api!!.genres() }
    when (state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Err -> ErrorBox(state.message, onRetry = { retry++ })
        is LoadState.Ok -> {
            val genres = state.data.genres
            if (genres.isEmpty()) EmptyState("还没有风格", "歌曲的流派标签会自动归类到这里。")
            else LazyColumn(contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp)) {
                items(genres, key = { it.id }) { genre -> GenreRow(genre, onClick = { onOpenGenre(genre) }) }
            }
        }
    }
}

// ------------------------------------------------------------------ folders

@Composable
private fun FoldersTab(app: AppContainer, onOpenFolder: (Folder) -> Unit) {
    val libraryVersion by app.libraryVersion.collectAsStateSafe()
    var retry by remember { mutableIntStateOf(0) }
    val state = loadState(libraryVersion, retry) { app.api!!.rootFolder() }
    val scope = rememberCoroutineScope()
    when (state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Err -> {
            if (state.message.contains("扫描")) EmptyState("音乐库尚未扫描", "请在 NAS 网页端「设置 › 音乐库位置」添加目录并扫描。")
            else ErrorBox(state.message, onRetry = { retry++ })
        }
        is LoadState.Ok -> FolderBody(app, state.data, scope, onOpenFolder, root = true)
    }
}
