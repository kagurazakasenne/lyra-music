package com.lyra.music.core

import kotlinx.serialization.Serializable

@Serializable
data class User(
    val id: Long = 0,
    val username: String = "",
    val displayName: String = "",
    val role: String = "member",
    val bio: String = "",
    val avatarHue: Int = 0,
    val createdAt: Long = 0,
) {
    val isAdmin: Boolean get() = role == "admin"
}

@Serializable
data class UserStats(val favorites: Int = 0, val plays: Int = 0)

@Serializable
data class Track(
    val id: Long = 0,
    val title: String = "",
    val artist: String = "",
    val artistId: Long? = null,
    val album: String = "",
    val albumId: Long? = null,
    val albumArtist: String = "",
    val genre: String = "",
    val genreId: Long? = null,
    val folderId: Long? = null,
    val folderPath: String = "",
    val year: Int = 0,
    val trackNo: Int = 0,
    val discNo: Int = 0,
    val durationMs: Long = 0,
    val format: String = "",
    val codec: String = "",
    val container: String = "",
    val bitrate: Int = 0,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val bitDepth: Int = 0,
    val fileSize: Long = 0,
    val filePath: String = "",
    val coverUrl: String = "",
    val hasLyrics: Boolean = false,
    val favorite: Boolean = false,
    val categoryId: Long? = null,
    val needsTranscode: Boolean = false,
)

@Serializable
data class TrackDetail(
    val id: Long = 0,
    val title: String = "",
    val artist: String = "",
    val artistId: Long? = null,
    val album: String = "",
    val albumId: Long? = null,
    val albumArtist: String = "",
    val genre: String = "",
    val folderPath: String = "",
    val year: Int = 0,
    val trackNo: Int = 0,
    val discNo: Int = 0,
    val durationMs: Long = 0,
    val format: String = "",
    val codec: String = "",
    val container: String = "",
    val bitrate: Int = 0,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val bitDepth: Int = 0,
    val fileSize: Long = 0,
    val filePath: String = "",
    val coverUrl: String = "",
    val hasLyrics: Boolean = false,
    val favorite: Boolean = false,
    val needsTranscode: Boolean = false,
    val lyrics: String = "",
    val lyricsSource: String = "",
    val lyricsSynced: Boolean = false,
    val absolutePath: String = "",
    val addedAt: Long = 0,
)

@Serializable
data class Album(
    val id: Long = 0,
    val title: String = "",
    val albumArtist: String = "",
    val artistId: Long? = null,
    val year: Int = 0,
    val coverUrl: String = "",
    val trackCount: Int = 0,
    val durationMs: Long = 0,
    val genre: String = "",
    val createdAt: Long = 0,
    val favorite: Boolean = false,
    val categoryId: Long? = null,
)

@Serializable
data class Artist(
    val id: Long = 0,
    val name: String = "",
    val albumCount: Int = 0,
    val trackCount: Int = 0,
    val coverUrl: String = "",
)

@Serializable
data class Genre(
    val id: Long = 0,
    val name: String = "",
    val trackCount: Int = 0,
    val coverUrl: String = "",
)

@Serializable
data class Folder(
    val id: Long = 0,
    val path: String = "",
    val name: String = "",
    val coverUrl: String = "",
    val directCount: Int = 0,
    val totalCount: Int = 0,
    val childCount: Int = 0,
    val favorite: Boolean = false,
    val categoryId: Long? = null,
)

/** A user-defined folder inside the personal favorites. */
@Serializable
data class FavoriteCategory(
    val id: Long = 0,
    val name: String = "",
    val isDefault: Boolean = false,
    val position: Int = 0,
    val createdAt: Long = 0,
    val trackCount: Int = 0,
    val albumCount: Int = 0,
    val folderCount: Int = 0,
    val itemCount: Int = 0,
)

@Serializable
data class FavoriteCategoriesResponse(val categories: List<FavoriteCategory> = emptyList())

@Serializable
data class CategoryResponse(val category: FavoriteCategory = FavoriteCategory())

@Serializable
data class Breadcrumb(val id: Long = 0, val name: String = "")

@Serializable
data class ScanStatus(
    val running: Boolean = false,
    val phase: String = "",
    val total: Int = 0,
    val processed: Int = 0,
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val failed: Int = 0,
    val startedAt: Long = 0,
    val finishedAt: Long = 0,
    val lastScanAt: Long = 0,
    val lastError: String = "",
)

@Serializable
data class LibraryStats(
    val tracks: Int = 0,
    val albums: Int = 0,
    val artists: Int = 0,
    val genres: Int = 0,
    val folders: Int = 0,
    val totalDurationMs: Long = 0,
    val totalSizeBytes: Long = 0,
    val initialized: Boolean = false,
    val lastScanAt: Long = 0,
)

@Serializable
data class HomeResponse(
    val stats: LibraryStats = LibraryStats(),
    val recent: List<Track> = emptyList(),
    val favorites: List<Track> = emptyList(),
    val favoriteAlbums: List<Album> = emptyList(),
    val favoriteFolders: List<Folder> = emptyList(),
    val favoriteCategories: List<FavoriteCategory> = emptyList(),
    val recentAlbums: List<Album> = emptyList(),
    val scan: ScanStatus = ScanStatus(),
)

@Serializable
data class FolderDetail(
    val folder: Folder = Folder(),
    val breadcrumbs: List<Breadcrumb> = emptyList(),
    val children: List<Folder> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

@Serializable
data class AlbumDetail(val album: Album = Album(), val tracks: List<Track> = emptyList())

@Serializable
data class ArtistDetail(
    val artist: Artist = Artist(),
    val albums: List<Album> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

@Serializable
data class GenreDetail(val genre: Genre = Genre(), val tracks: List<Track> = emptyList())

@Serializable
data class SearchResponse(
    val query: String = "",
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val genres: List<Genre> = emptyList(),
    val folders: List<Folder> = emptyList(),
)

@Serializable
data class ProfileResponse(
    val user: User = User(),
    val stats: UserStats = UserStats(),
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val favoriteCategories: List<FavoriteCategory> = emptyList(),
)

@Serializable
data class AuthStatus(
    val setupRequired: Boolean = false,
    val authenticated: Boolean = false,
    val user: User? = null,
)

@Serializable
data class RootSetting(val path: String, val name: String = "")

@Serializable
data class LibraryRoot(
    val path: String = "",
    val name: String = "",
    val prefix: String = "",
    val exists: Boolean = false,
    val isDir: Boolean = false,
    val mounted: Boolean = false,
    val tracks: Int = 0,
)

@Serializable
data class RootCandidate(
    val path: String = "",
    val name: String = "",
    val mounted: Boolean = false,
    val exists: Boolean = false,
    val isDir: Boolean = false,
    val inUse: Boolean = false,
)

@Serializable
data class LibrarySettings(
    val roots: List<LibraryRoot> = emptyList(),
    val candidates: List<RootCandidate> = emptyList(),
    val multi: Boolean = false,
    val needsRescan: Boolean = false,
    val scan: ScanStatus = ScanStatus(),
)

@Serializable
data class PrefetchStatus(
    val running: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val queued: Int = 0,
)

@Serializable
data class CacheStatus(
    val enabled: Boolean = false,
    val limitBytes: Long = 0,
    val usedBytes: Long = 0,
    val files: Int = 0,
    val transcodeUsedBytes: Long = 0,
    val transcodeFiles: Int = 0,
    val prefetch: PrefetchStatus = PrefetchStatus(),
)

@Serializable
data class HealthInfo(
    val status: String = "",
    val name: String = "",
    val version: String = "",
    val time: Long = 0,
    val tlsFingerprint: String = "",
    val tlsPort: String = "",
)

@Serializable
data class RoamResponse(val tracks: List<Track> = emptyList(), val count: Int = 0)

@Serializable
data class TracksResponse(
    val tracks: List<Track> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
)

@Serializable
data class FolderTracksResponse(val tracks: List<Track> = emptyList(), val total: Int = 0)

@Serializable
data class AlbumsResponse(
    val albums: List<Album> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
)

@Serializable
data class ArtistsResponse(
    val artists: List<Artist> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
)

@Serializable
data class GenresResponse(val genres: List<Genre> = emptyList())

@Serializable
data class FavoriteIdsResponse(
    val ids: List<Long> = emptyList(),
    val albumIds: List<Long> = emptyList(),
    val folderIds: List<Long> = emptyList(),
)

@Serializable
data class MeResponse(val user: User = User(), val stats: UserStats = UserStats())

@Serializable
data class PrefetchResponse(val queued: Int = 0, val total: Int = 0)

@Serializable
data class ErrorBody(val error: String = "")
