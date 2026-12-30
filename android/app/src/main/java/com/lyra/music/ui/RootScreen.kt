package com.lyra.music.ui

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.lyra.music.AppContainer
import com.lyra.music.SessionState
import com.lyra.music.core.User
import com.lyra.music.player.PlaybackService
import com.lyra.music.player.PlayerUiState
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

sealed interface Dest {
    data object Home : Dest
    data object Library : Dest
    data object Search : Dest
    data object Me : Dest
    data class AlbumPage(val id: Long) : Dest
    data class ArtistPage(val id: Long) : Dest
    data class GenrePage(val id: Long) : Dest
    data class FolderPage(val id: Long) : Dest
    data object Downloads : Dest
    data object Settings : Dest
}

@Composable
fun LyraRoot(app: AppContainer) {
    val themeMode by app.themeMode.collectAsStateSafe()
    val dark = when (themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    LyraTheme(darkTheme = dark) {
        val session by app.session.collectAsStateSafe()
        CompositionLocalProvider(LocalApp provides app) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when (val s = session) {
                    is SessionState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LyraLogo(72.dp) }
                    is SessionState.LoggedOut -> LoginScreen(app, s.notice)
                    is SessionState.LoggedIn -> {
                        CompositionLocalProvider(LocalBaseUrl provides s.api.baseUrl) {
                            LoggedInRoot(app, s.user)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoggedInRoot(app: AppContainer, user: User) {
    val stack = remember { mutableStateListOf<Dest>(Dest.Home) }
    var showPlayer by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val current = stack.last()

    // Global toast messages (download failures, favourite errors, …).
    LaunchedEffect(Unit) {
        launch { app.messages.collect { snackbar.showSnackbar(it) } }
        launch { app.offline.messages.collect { snackbar.showSnackbar(it) } }
    }

    // Android 13+ needs runtime permission for the playback notification.
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    BackHandler(enabled = showPlayer || stack.size > 1) {
        if (showPlayer) showPlayer = false else stack.removeAt(stack.lastIndex)
    }

    // Global "收藏到分类" picker: any heart / favorite button in the app opens it.
    val pendingFavorite by app.pendingFavorite.collectAsStateSafe()
    val favoriteCategories by app.favoriteCategories.collectAsStateSafe()

    val player = app.currentPlayer
    val playerFlow = remember(player) { player?.state ?: MutableStateFlow(PlayerUiState()) }
    val playerState by playerFlow.collectAsStateSafe()

    // Surface playback errors once, wherever the user is.
    LaunchedEffect(playerState.error) {
        val err = playerState.error
        if (err != null) {
            snackbar.showSnackbar(err)
            player?.clearError()
        }
    }

    // Bind the MediaSessionService while signed in: this gives playback its
    // media notification and keeps it alive in the background.
    DisposableEffect(player, context) {
        var controller: MediaController? = null
        var future: ListenableFuture<MediaController>? = null
        if (player != null) {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val f = MediaController.Builder(context, token).buildAsync()
            future = f
            f.addListener({
                try {
                    controller = f.get()
                } catch (_: Exception) {
                    // Service unavailable (e.g. process shutting down).
                }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose {
            controller?.release()
            future?.let { MediaController.releaseFuture(it) }
        }
    }

    fun push(dest: Dest) {
        stack.add(dest)
    }

    fun switchTab(dest: Dest) {
        stack.clear()
        stack.add(dest)
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column {
                    if (playerState.currentTrackId > 0) {
                        MiniPlayer(playerState, onOpen = { showPlayer = true })
                    }
                    if (stack.size == 1) {
                        BottomTabs(current, onSelect = ::switchTab)
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (current) {
                    Dest.Home -> HomeScreen(
                        app = app,
                        user = user,
                        onOpenAlbum = { push(Dest.AlbumPage(it.id)) },
                        onOpenFolder = { push(Dest.FolderPage(it.id)) },
                        onOpenMe = { switchTab(Dest.Me) },
                        onOpenLibrary = { switchTab(Dest.Library) },
                    )
                    Dest.Library -> LibraryScreen(
                        app = app,
                        onOpenAlbum = { push(Dest.AlbumPage(it.id)) },
                        onOpenArtist = { push(Dest.ArtistPage(it.id)) },
                        onOpenGenre = { push(Dest.GenrePage(it.id)) },
                        onOpenFolder = { push(Dest.FolderPage(it.id)) },
                        onOpenSearch = { switchTab(Dest.Search) },
                    )
                    Dest.Search -> SearchScreen(
                        app = app,
                        onOpenAlbum = { push(Dest.AlbumPage(it.id)) },
                        onOpenArtist = { push(Dest.ArtistPage(it.id)) },
                        onOpenGenre = { push(Dest.GenrePage(it.id)) },
                        onOpenFolder = { push(Dest.FolderPage(it.id)) },
                    )
                    Dest.Me -> ProfileScreen(
                        app = app,
                        user = user,
                        onOpenDownloads = { push(Dest.Downloads) },
                        onOpenSettings = { push(Dest.Settings) },
                        onOpenAlbum = { push(Dest.AlbumPage(it.id)) },
                        onOpenFolder = { push(Dest.FolderPage(it.id)) },
                        onOpenArtist = { push(Dest.ArtistPage(it.id)) },
                    )
                    is Dest.AlbumPage -> DetailScaffold("专辑", onBack = ::pop) { AlbumDetailScreen(app, current.id) }
                    is Dest.ArtistPage -> DetailScaffold("歌手", onBack = ::pop) { ArtistDetailScreen(app, current.id) { push(Dest.AlbumPage(it.id)) } }
                    is Dest.GenrePage -> DetailScaffold("风格", onBack = ::pop) { GenreDetailScreen(app, current.id) }
                    is Dest.FolderPage -> DetailScaffold("文件夹", onBack = ::pop) { FolderScreen(app, current.id) { push(Dest.FolderPage(it.id)) } }
                    Dest.Downloads -> DetailScaffold("离线下载", onBack = ::pop) { DownloadsScreen(app) }
                    Dest.Settings -> DetailScaffold("设置", onBack = ::pop) { SettingsScreen(app, user.isAdmin) }
                }
            }
        }

        AnimatedVisibility(
            visible = showPlayer,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it }),
        ) {
            NowPlayingScreen(app, onClose = { showPlayer = false })
        }

        pendingFavorite?.let { pick ->
            FavoritePickerDialog(
                pick = pick,
                categories = favoriteCategories,
                onDismiss = { app.dismissFavoritePicker() },
                onPick = { catId -> app.confirmFavorite(catId) },
                onCreate = { name -> app.createCategory(name) },
            )
        }
    }
}

@Composable
private fun DetailScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
            Spacer(Modifier.width(4.dp))
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun BottomTabs(current: Dest, onSelect: (Dest) -> Unit) {
    val items: List<Triple<Dest, ImageVector, String>> = listOf(
        Triple(Dest.Home, Icons.Filled.Home, "首页"),
        Triple(Dest.Library, Icons.Filled.LibraryMusic, "资料库"),
        Triple(Dest.Search, Icons.Filled.Search, "搜索"),
        Triple(Dest.Me, Icons.Filled.Person, "我的"),
    )
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
        items.forEach { (dest, icon, label) ->
            val selected = current == dest
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(dest) },
                icon = { Icon(icon, contentDescription = label) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

@Composable
private fun MiniPlayer(state: PlayerUiState, onOpen: () -> Unit) {
    val app = LocalApp.current
    val player = app.currentPlayer
    val fraction = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp, tonalElevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(url = state.coverUrl, modifier = Modifier.size(42.dp), corner = 9.dp, seed = state.currentTrackId.toInt())
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title.ifBlank { "未在播放" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.artist.ifBlank { "Lyra" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { player?.togglePlay() }) {
                    if (state.isBuffering && state.isPlaying) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp), color = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.isPlaying) "暂停" else "播放",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                IconButton(onClick = { player?.next() }) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "下一首", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
