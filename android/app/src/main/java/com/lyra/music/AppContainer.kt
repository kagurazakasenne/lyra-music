package com.lyra.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.lyra.music.core.ApiException
import com.lyra.music.core.AppPrefs
import com.lyra.music.core.LyraApi
import com.lyra.music.core.NetworkException
import com.lyra.music.core.OfflineStore
import com.lyra.music.core.SecureStore
import com.lyra.music.core.TlsPinException
import com.lyra.music.core.User
import com.lyra.music.player.PlayerController
import com.lyra.music.ui.DEFAULT_CATEGORY_NAME
import com.lyra.music.ui.resolveFavoriteCategoryId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Something the user just asked to favorite; the picker asks which category to file it in. */
data class PendingFavorite(val kind: String, val refId: Long, val title: String)

sealed interface SessionState {
    data object Loading : SessionState
    /** Not signed in. [api] is set when a trusted server is already configured. */
    data class LoggedOut(val api: LyraApi? = null, val notice: String? = null) : SessionState
    data class LoggedIn(val api: LyraApi, val user: User, val player: PlayerController) : SessionState
}

/**
 * Application-wide singletons and session state. Everything here is created
 * once per process; screens observe the flows and call the methods.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    val prefs = AppPrefs(appContext)
    val secure = SecureStore(appContext)
    val offline = OfflineStore(appContext, secure)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _session = MutableStateFlow<SessionState>(SessionState.Loading)
    val session: StateFlow<SessionState> = _session.asStateFlow()

    private val _favorites = MutableStateFlow<Set<Long>>(emptySet())
    val favorites: StateFlow<Set<Long>> = _favorites.asStateFlow()

    /** Explicitly favorited whole albums (hearted-track albums are not included). */
    private val _favoriteAlbums = MutableStateFlow<Set<Long>>(emptySet())
    val favoriteAlbums: StateFlow<Set<Long>> = _favoriteAlbums.asStateFlow()

    private val _favoriteFolders = MutableStateFlow<Set<Long>>(emptySet())
    val favoriteFolders: StateFlow<Set<Long>> = _favoriteFolders.asStateFlow()

    private val _favoriteCategories = MutableStateFlow<List<com.lyra.music.core.FavoriteCategory>>(emptyList())
    val favoriteCategories: StateFlow<List<com.lyra.music.core.FavoriteCategory>> = _favoriteCategories.asStateFlow()

    /** Non-null while the "收藏到分类" picker is open. */
    private val _pendingFavorite = MutableStateFlow<PendingFavorite?>(null)
    val pendingFavorite: StateFlow<PendingFavorite?> = _pendingFavorite.asStateFlow()

    /** Incremented whenever recent plays / favorites / offline files change. */
    private val _dataVersion = MutableStateFlow(0)
    val dataVersion: StateFlow<Int> = _dataVersion.asStateFlow()

    /** Incremented when the library structure changes (scan finished, roots saved). */
    private val _libraryVersion = MutableStateFlow(0)
    val libraryVersion: StateFlow<Int> = _libraryVersion.asStateFlow()

    private val _themeMode = MutableStateFlow(prefs.themeMode)
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    private val _wifiOnly = MutableStateFlow(prefs.wifiOnlyDownloads)
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val currentPlayer: PlayerController?
        get() = (_session.value as? SessionState.LoggedIn)?.player

    private var bootstrapped = false
    private var playerInstance: PlayerController? = null
    @Volatile
    private var activeApi: LyraApi? = null

    fun toast(message: String) {
        _messages.tryEmit(message)
    }

    fun bumpData() {
        _dataVersion.update { it + 1 }
    }

    fun bumpLibrary() {
        _libraryVersion.update { it + 1 }
    }

    fun setThemeMode(mode: Int) {
        prefs.themeMode = mode
        _themeMode.value = mode
    }

    fun setWifiOnly(on: Boolean) {
        prefs.wifiOnlyDownloads = on
        _wifiOnly.value = on
    }

    /** Restores a saved session on cold start. */
    fun bootstrap() {
        if (bootstrapped) return
        bootstrapped = true
        val cfg = prefs.server()
        if (cfg == null) {
            _session.value = SessionState.LoggedOut()
            return
        }
        scope.launch {
            val api = LyraApi(cfg, secure)
            api.onUnauthorized = { scope.launch { sessionExpired(api) } }
            try {
                val st = api.authStatus()
                val user = st.user
                if (st.authenticated && user != null) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) { onLoggedIn(api, user) }
                } else {
                    _session.value = SessionState.LoggedOut(api)
                }
            } catch (e: TlsPinException) {
                _session.value = SessionState.LoggedOut(null, "服务器证书指纹已变更，请重新登录并核对指纹")
            } catch (e: Exception) {
                // Server unreachable right now: keep the saved server so the login screen can retry.
                _session.value = SessionState.LoggedOut(api)
            }
        }
    }

    /** Called after a successful login on a pinned API client. */
    fun onLoggedIn(api: LyraApi, user: User) {
        activeApi = api
        // One ExoPlayer for the whole process: reused across logout/login so the
        // MediaSessionService never holds a released player.
        val player = playerInstance ?: PlayerController(appContext, offline) { activeApi }.also {
            it.onTrackStarted = { id -> onTrackStarted(id) }
            playerInstance = it
        }
        (appContext as? LyraApp)?.installImageLoader(api)
        _session.value = SessionState.LoggedIn(api, user, player)
        scope.launch {
            try {
                val ids = api.favoriteIds()
                _favorites.value = ids.ids.toSet()
                _favoriteAlbums.value = ids.albumIds.toSet()
                _favoriteFolders.value = ids.folderIds.toSet()
            } catch (_: Exception) {
                _favorites.value = emptySet()
                _favoriteAlbums.value = emptySet()
                _favoriteFolders.value = emptySet()
            }
            refreshCategories(api)
            bumpData()
            bumpLibrary()
        }
    }

    private suspend fun refreshCategories(api: LyraApi) {
        try {
            _favoriteCategories.value = api.favoriteCategories().categories
        } catch (_: Exception) {
            // Keep the previous list; the next mutation or refresh will retry.
        }
    }

    private fun clearFavorites() {
        _favorites.value = emptySet()
        _favoriteAlbums.value = emptySet()
        _favoriteFolders.value = emptySet()
        _favoriteCategories.value = emptyList()
        _pendingFavorite.value = null
    }

    private fun onTrackStarted(trackId: Long) {
        val api = activeApi ?: return
        scope.launch {
            try {
                api.recordPlay(trackId)
                _dataVersion.update { it + 1 }
            } catch (_: Exception) {
                // Play history is best-effort (for example while offline).
            }
        }
    }

    fun logout() {
        val cur = _session.value
        if (cur is SessionState.LoggedIn) {
            cur.player.stop()
            scope.launch {
                try {
                    cur.api.logout()
                } catch (_: Exception) {
                    cur.api.cookieJar.clear()
                }
            }
            activeApi = null
            clearFavorites()
            _session.value = SessionState.LoggedOut(cur.api)
        }
    }

    private fun sessionExpired(api: LyraApi) {
        val cur = _session.value
        if (cur is SessionState.LoggedIn && cur.api === api) {
            cur.player.pause()
            activeApi = null
            clearFavorites()
            _session.value = SessionState.LoggedOut(api, "登录状态已失效，请重新登录")
        }
    }

    fun toggleFavorite(trackId: Long) {
        val cur = _session.value as? SessionState.LoggedIn ?: return
        val wasFavorite = trackId in _favorites.value
        val target = !wasFavorite
        _favorites.update { if (target) it + trackId else it - trackId }
        scope.launch {
            try {
                cur.api.setFavorite(trackId, target)
                refreshCategories(cur.api)
                bumpData()
            } catch (e: Exception) {
                _favorites.update { if (wasFavorite) it + trackId else it - trackId }
                toast(e.message ?: "操作失败")
            }
        }
    }

    /** Favorites / unfavorites a whole album, optimistically updating the UI. */
    fun toggleAlbumFavorite(albumId: Long) {
        val cur = _session.value as? SessionState.LoggedIn ?: return
        val wasFavorite = albumId in _favoriteAlbums.value
        val target = !wasFavorite
        _favoriteAlbums.update { if (target) it + albumId else it - albumId }
        scope.launch {
            try {
                cur.api.setAlbumFavorite(albumId, target)
                refreshCategories(cur.api)
                bumpData()
            } catch (e: Exception) {
                _favoriteAlbums.update { if (wasFavorite) it + albumId else it - albumId }
                toast(e.message ?: "操作失败")
            }
        }
    }

    /** Favorites / unfavorites a whole folder, optimistically updating the UI. */
    fun toggleFolderFavorite(folderId: Long) {
        val cur = _session.value as? SessionState.LoggedIn ?: return
        val wasFavorite = folderId in _favoriteFolders.value
        val target = !wasFavorite
        _favoriteFolders.update { if (target) it + folderId else it - folderId }
        scope.launch {
            try {
                cur.api.setFolderFavorite(folderId, target)
                refreshCategories(cur.api)
                bumpData()
            } catch (e: Exception) {
                _favoriteFolders.update { if (wasFavorite) it + folderId else it - folderId }
                toast(e.message ?: "操作失败")
            }
        }
    }

    // ------------------------------------------------------------------ favorite picker

    /**
     * Hearts a track. Already hearted tracks are un-favorited immediately; new
     * favorites open the category picker instead of silently landing somewhere.
     */
    fun favoriteTrack(trackId: Long, title: String) {
        if (trackId in _favorites.value) {
            toggleFavorite(trackId)
            return
        }
        _pendingFavorite.value = PendingFavorite("track", trackId, title)
    }

    /** Favorites a whole album: opens the picker when new, un-favorites immediately when already explicit. */
    fun favoriteAlbum(albumId: Long, title: String) {
        if (albumId in _favoriteAlbums.value) {
            toggleAlbumFavorite(albumId)
            return
        }
        _pendingFavorite.value = PendingFavorite("album", albumId, title)
    }

    /** Favorites a whole folder: opens the picker when new, un-favorites immediately when already favorited. */
    fun favoriteFolder(folderId: Long, title: String) {
        if (folderId in _favoriteFolders.value) {
            toggleFolderFavorite(folderId)
            return
        }
        _pendingFavorite.value = PendingFavorite("folder", folderId, title)
    }

    fun dismissFavoritePicker() {
        _pendingFavorite.value = null
    }

    /**
     * Completes the pending favorite into [categoryId] in a single request
     * (null / 0 = 默认收藏夹). Optimistically updates the hearts, then refreshes
     * the category counts and shows a toast naming the chosen folder.
     */
    fun confirmFavorite(categoryId: Long?) {
        val p = _pendingFavorite.value ?: return
        _pendingFavorite.value = null
        val cur = _session.value as? SessionState.LoggedIn ?: return
        val catId = resolveFavoriteCategoryId(categoryId)
        val label = if (catId == null) DEFAULT_CATEGORY_NAME else (_favoriteCategories.value.firstOrNull { it.id == catId }?.name ?: "分类")
        val prefix = when (p.kind) {
            "album" -> "已收藏整张专辑到"
            "folder" -> "已收藏整个文件夹到"
            else -> "已收藏到"
        }
        when (p.kind) {
            "track" -> _favorites.update { it + p.refId }
            "album" -> _favoriteAlbums.update { it + p.refId }
            else -> _favoriteFolders.update { it + p.refId }
        }
        scope.launch {
            try {
                when (p.kind) {
                    "track" -> cur.api.setFavorite(p.refId, true, catId)
                    "album" -> cur.api.setAlbumFavorite(p.refId, true, catId)
                    else -> cur.api.setFolderFavorite(p.refId, true, catId)
                }
                refreshCategories(cur.api)
                bumpData()
                toast("$prefix「$label」")
            } catch (e: Exception) {
                when (p.kind) {
                    "track" -> _favorites.update { it - p.refId }
                    "album" -> _favoriteAlbums.update { it - p.refId }
                    else -> _favoriteFolders.update { it - p.refId }
                }
                toast(e.message ?: "收藏失败")
            }
        }
    }

    /** Moves a favorited track ("track"), album ("album") or folder ("folder") into a category; null = 默认收藏夹. */
    fun assignFavoriteCategory(kind: String, refId: Long, categoryId: Long?) {
        val cur = _session.value as? SessionState.LoggedIn ?: return
        scope.launch {
            try {
                cur.api.setFavoriteCategory(kind, refId, categoryId)
                refreshCategories(cur.api)
                bumpData()
            } catch (e: Exception) {
                toast(e.message ?: "分类失败")
            }
        }
    }

    suspend fun createCategory(name: String): com.lyra.music.core.FavoriteCategory {
        val cur = _session.value as? SessionState.LoggedIn ?: throw IllegalStateException("未登录")
        val cat = cur.api.createFavoriteCategory(name)
        refreshCategories(cur.api)
        bumpData()
        return cat
    }

    suspend fun renameCategory(id: Long, name: String) {
        val cur = _session.value as? SessionState.LoggedIn ?: throw IllegalStateException("未登录")
        cur.api.renameFavoriteCategory(id, name)
        refreshCategories(cur.api)
        bumpData()
    }

    suspend fun deleteCategory(id: Long) {
        val cur = _session.value as? SessionState.LoggedIn ?: throw IllegalStateException("未登录")
        cur.api.deleteFavoriteCategory(id)
        refreshCategories(cur.api)
        bumpData()
    }

    /**
     * Queues tracks for encrypted offline storage, honouring the "Wi-Fi only"
     * preference (unmetered networks: Wi-Fi or Ethernet). Returns how many were queued.
     */
    fun download(tracks: List<com.lyra.music.core.Track>): Int {
        val cur = _session.value as? SessionState.LoggedIn ?: return 0
        if (_wifiOnly.value && !isUnmetered(appContext)) {
            toast("已开启仅 Wi-Fi 下载，当前网络不可下载")
            return 0
        }
        var queued = 0
        for (t in tracks) {
            if (!offline.isDownloaded(t.id)) {
                offline.download(t, cur.api)
                queued++
            }
        }
        if (queued > 0) toast("已开始离线下载 $queued 首歌曲")
        return queued
    }

    private fun isUnmetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    companion object {
        fun describeError(e: Throwable): String = when (e) {
            is ApiException -> e.message ?: "请求失败"
            is NetworkException -> e.message ?: "网络连接失败"
            is TlsPinException -> e.message ?: "服务器证书校验失败"
            else -> e.message ?: "操作失败"
        }
    }
}
