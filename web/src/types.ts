export interface User {
  id: number;
  username: string;
  display_name: string;
  role: 'admin' | 'member';
  bio: string;
  avatar_hue: number;
  created_at: number;
}

export interface UserStats {
  favorites: number;
  plays: number;
}

export interface Track {
  id: number;
  title: string;
  artist: string;
  artist_id?: number;
  album: string;
  album_id?: number;
  album_artist: string;
  genre: string;
  genre_id?: number;
  folder_id?: number;
  folder_path: string;
  year: number;
  track_no: number;
  disc_no: number;
  duration_ms: number;
  format: string;
  codec: string;
  container: string;
  bitrate: number;
  sample_rate: number;
  channels: number;
  bit_depth: number;
  file_size: number;
  file_path: string;
  cover_url: string;
  has_lyrics: boolean;
  favorite: boolean;
  category_id?: number;
  needs_transcode: boolean;
}

export interface TrackDetail extends Track {
  lyrics: string;
  lyrics_source: '' | 'lrc' | 'embedded' | 'txt';
  lyrics_synced: boolean;
  absolute_path: string;
  added_at: number;
}

export interface Album {
  id: number;
  title: string;
  album_artist: string;
  artist_id?: number;
  year: number;
  cover_url: string;
  track_count: number;
  duration_ms: number;
  genre: string;
  created_at: number;
  favorite?: boolean;
  category_id?: number;
}

export interface FavoriteCategory {
  id: number;
  name: string;
  position: number;
  created_at: number;
  /** True for the built-in "默认收藏夹" (id 0) that owns everything without an explicit category. */
  is_default?: boolean;
  track_count: number;
  album_count: number;
  folder_count: number;
  item_count: number;
}

export interface Artist {
  id: number;
  name: string;
  album_count: number;
  track_count: number;
  cover_url: string;
}

export interface Genre {
  id: number;
  name: string;
  track_count: number;
  cover_url: string;
}

export interface Folder {
  id: number;
  path: string;
  name: string;
  cover_url: string;
  direct_count: number;
  total_count: number;
  child_count: number;
  favorite?: boolean;
  category_id?: number;
}

export interface Breadcrumb {
  id: number;
  name: string;
}

export interface ScanStatus {
  running: boolean;
  phase: string;
  total: number;
  processed: number;
  added: number;
  updated: number;
  removed: number;
  failed: number;
  started_at: number;
  finished_at: number;
  last_scan_at: number;
  last_error: string;
}

export interface LibraryStats {
  tracks: number;
  albums: number;
  artists: number;
  genres: number;
  folders: number;
  total_duration_ms: number;
  total_size_bytes: number;
  initialized: boolean;
  last_scan_at: number;
}

export interface HomeResponse {
  stats: LibraryStats;
  recent: Track[];
  favorites: Track[];
  favorite_albums: Album[];
  favorite_folders: Folder[];
  favorite_categories: FavoriteCategory[];
  recent_albums: Album[];
  scan: ScanStatus;
}

export interface FolderDetail {
  folder: Folder;
  breadcrumbs: Breadcrumb[];
  children: Folder[];
  tracks: Track[];
}

export interface AlbumDetail {
  album: Album;
  tracks: Track[];
}

export interface ArtistDetail {
  artist: Artist;
  albums: Album[];
  tracks: Track[];
}

export interface GenreDetail {
  genre: Genre;
  tracks: Track[];
}

export interface SearchResponse {
  query: string;
  tracks: Track[];
  albums: Album[];
  artists: Artist[];
  genres: Genre[];
  folders: Folder[];
}

export interface ProfileResponse {
  user: User;
  stats: UserStats;
  tracks: Track[];
  albums: Album[];
  artists: Artist[];
  folders: Folder[];
  favorite_categories: FavoriteCategory[];
}

export interface FavoriteIDsResponse {
  ids: number[];
  album_ids: number[];
  folder_ids: number[];
}

export type FavoriteKind = 'track' | 'album' | 'folder';

export interface AuthStatus {
  setup_required: boolean;
  authenticated: boolean;
  user: User | null;
}

export type RepeatMode = 'off' | 'all' | 'one';

export interface RootSetting {
  path: string;
  name?: string;
}

export interface LibraryRoot {
  path: string;
  name: string;
  prefix: string;
  exists: boolean;
  is_dir: boolean;
  mounted: boolean;
  tracks: number;
}

export interface RootCandidate {
  path: string;
  name: string;
  mounted: boolean;
  exists: boolean;
  is_dir: boolean;
  in_use: boolean;
}

export interface LibrarySettings {
  roots: LibraryRoot[];
  candidates: RootCandidate[];
  multi: boolean;
  needs_rescan: boolean;
  scan: ScanStatus;
}

export interface PrefetchStatus {
  running: boolean;
  total: number;
  done: number;
  failed: number;
  queued: number;
}

export interface CacheStatus {
  enabled: boolean;
  limit_bytes: number;
  used_bytes: number;
  files: number;
  transcode_used_bytes: number;
  transcode_files: number;
  prefetch: PrefetchStatus;
}

export interface HealthInfo {
  status: string;
  name?: string;
  version: string;
  time: number;
  tls_fingerprint?: string;
  tls_port?: string;
}
