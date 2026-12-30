package model

// User is the public representation of an account. Password hashes never leave the store.
type User struct {
	ID          int64  `json:"id"`
	Username    string `json:"username"`
	DisplayName string `json:"display_name"`
	Role        string `json:"role"`
	Bio         string `json:"bio"`
	AvatarHue   int    `json:"avatar_hue"`
	CreatedAt   int64  `json:"created_at"`
}

type UserStats struct {
	Favorites int `json:"favorites"`
	Plays     int `json:"plays"`
}

type Track struct {
	ID             int64  `json:"id"`
	Title          string `json:"title"`
	Artist         string `json:"artist"`
	ArtistID       *int64 `json:"artist_id,omitempty"`
	Album          string `json:"album"`
	AlbumID        *int64 `json:"album_id,omitempty"`
	AlbumArtist    string `json:"album_artist"`
	Genre          string `json:"genre"`
	GenreID        *int64 `json:"genre_id,omitempty"`
	FolderID       *int64 `json:"folder_id,omitempty"`
	FolderPath     string `json:"folder_path"`
	Year           int    `json:"year"`
	TrackNo        int    `json:"track_no"`
	DiscNo         int    `json:"disc_no"`
	DurationMS     int64  `json:"duration_ms"`
	Format         string `json:"format"`
	Codec          string `json:"codec"`
	Container      string `json:"container"`
	Bitrate        int    `json:"bitrate"`
	SampleRate     int    `json:"sample_rate"`
	Channels       int    `json:"channels"`
	BitDepth       int    `json:"bit_depth"`
	FileSize       int64  `json:"file_size"`
	FilePath       string `json:"file_path"`
	CoverURL       string `json:"cover_url"`
	HasLyrics      bool   `json:"has_lyrics"`
	Favorite       bool   `json:"favorite"`
	CategoryID     *int64 `json:"category_id,omitempty"`
	NeedsTranscode bool   `json:"needs_transcode"`

	// CoverID is used internally to build CoverURL and is never serialized.
	CoverID *int64 `json:"-"`
}

type TrackDetail struct {
	Track
	Lyrics       string `json:"lyrics"`
	LyricsSource string `json:"lyrics_source"`
	LyricsSynced bool   `json:"lyrics_synced"`
	AbsolutePath string `json:"absolute_path"`
	AddedAt      int64  `json:"added_at"`
}

type Album struct {
	ID          int64  `json:"id"`
	Title       string `json:"title"`
	AlbumArtist string `json:"album_artist"`
	ArtistID    *int64 `json:"artist_id,omitempty"`
	Year        int    `json:"year"`
	CoverURL    string `json:"cover_url"`
	TrackCount  int    `json:"track_count"`
	DurationMS  int64  `json:"duration_ms"`
	Genre       string `json:"genre"`
	CreatedAt   int64  `json:"created_at"`
	Favorite    bool   `json:"favorite"`
	CategoryID  *int64 `json:"category_id,omitempty"`

	CoverID *int64 `json:"-"`
}

type Artist struct {
	ID         int64  `json:"id"`
	Name       string `json:"name"`
	AlbumCount int    `json:"album_count"`
	TrackCount int    `json:"track_count"`
	CoverURL   string `json:"cover_url"`

	CoverID *int64 `json:"-"`
}

type Genre struct {
	ID         int64  `json:"id"`
	Name       string `json:"name"`
	TrackCount int    `json:"track_count"`
	CoverURL   string `json:"cover_url"`

	CoverID *int64 `json:"-"`
}

type Folder struct {
	ID          int64  `json:"id"`
	Path        string `json:"path"`
	Name        string `json:"name"`
	ParentPath  string `json:"-"`
	CoverURL    string `json:"cover_url"`
	DirectCount int    `json:"direct_count"`
	TotalCount  int    `json:"total_count"`
	ChildCount  int    `json:"child_count"`
	Favorite    bool   `json:"favorite"`
	CategoryID  *int64 `json:"category_id,omitempty"`

	CoverID *int64 `json:"-"`
}

// FavoriteCategory is a folder inside the personal favorites: either the
// built-in default one (ID 0, IsDefault) or a user-created category. Every
// favorited track, album or folder belongs to exactly one category; items
// without a category_id live in the default one.
type FavoriteCategory struct {
	ID          int64  `json:"id"`
	Name        string `json:"name"`
	Position    int    `json:"position"`
	CreatedAt   int64  `json:"created_at"`
	IsDefault   bool   `json:"is_default,omitempty"`
	TrackCount  int    `json:"track_count"`
	AlbumCount  int    `json:"album_count"`
	FolderCount int    `json:"folder_count"`
	ItemCount   int    `json:"item_count"`
}

type Breadcrumb struct {
	ID   int64  `json:"id"`
	Name string `json:"name"`
}

type Cover struct {
	ID        int64
	Hash      string
	FileName  string
	Width     int
	Height    int
	Bytes     int64
	CreatedAt int64
}

type TrackFile struct {
	ID             int64
	RelPath        string
	Title          string
	Artist         string
	Format         string
	Codec          string
	Container      string
	NeedsTranscode bool
	FileMtime      int64
	FileSize       int64
	DurationMS     int64
	CoverURL       string
}

type ScanStatus struct {
	Running    bool   `json:"running"`
	Phase      string `json:"phase"`
	Total      int    `json:"total"`
	Processed  int    `json:"processed"`
	Added      int    `json:"added"`
	Updated    int    `json:"updated"`
	Removed    int    `json:"removed"`
	Failed     int    `json:"failed"`
	StartedAt  int64  `json:"started_at"`
	FinishedAt int64  `json:"finished_at"`
	LastScanAt int64  `json:"last_scan_at"`
	LastError  string `json:"last_error"`
}

type LibraryStats struct {
	Tracks        int64 `json:"tracks"`
	Albums        int64 `json:"albums"`
	Artists       int64 `json:"artists"`
	Genres        int64 `json:"genres"`
	Folders       int64 `json:"folders"`
	TotalDuration int64 `json:"total_duration_ms"`
	TotalSize     int64 `json:"total_size_bytes"`
	Initialized   bool  `json:"initialized"`
	LastScanAt    int64 `json:"last_scan_at"`
}

type HomeResponse struct {
	Stats              LibraryStats       `json:"stats"`
	Recent             []Track            `json:"recent"`
	Favorites          []Track            `json:"favorites"`
	FavoriteAlbums     []Album            `json:"favorite_albums"`
	FavoriteFolders    []Folder           `json:"favorite_folders"`
	FavoriteCategories []FavoriteCategory `json:"favorite_categories"`
	RecentAlbums       []Album            `json:"recent_albums"`
	Scan               ScanStatus         `json:"scan"`
}

type SearchResponse struct {
	Query   string   `json:"query"`
	Tracks  []Track  `json:"tracks"`
	Albums  []Album  `json:"albums"`
	Artists []Artist `json:"artists"`
	Genres  []Genre  `json:"genres"`
	Folders []Folder `json:"folders"`
}

// LibraryRoot describes one configured music directory as seen by the server.
type LibraryRoot struct {
	Path    string `json:"path"`
	Name    string `json:"name"`
	Prefix  string `json:"prefix"`
	Exists  bool   `json:"exists"`
	IsDir   bool   `json:"is_dir"`
	Mounted bool   `json:"mounted"`
	Tracks  int64  `json:"tracks"`
}

// RootCandidate is a directory the admin can pick as a music root.
type RootCandidate struct {
	Path    string `json:"path"`
	Name    string `json:"name"`
	Mounted bool   `json:"mounted"`
	Exists  bool   `json:"exists"`
	IsDir   bool   `json:"is_dir"`
	InUse   bool   `json:"in_use"`
}

type LibrarySettings struct {
	Roots       []LibraryRoot   `json:"roots"`
	Candidates  []RootCandidate `json:"candidates"`
	Multi       bool            `json:"multi"`
	NeedsRescan bool            `json:"needs_rescan"`
	Scan        ScanStatus      `json:"scan"`
}

type PrefetchStatus struct {
	Running bool `json:"running"`
	Total   int  `json:"total"`
	Done    int  `json:"done"`
	Failed  int  `json:"failed"`
	Queued  int  `json:"queued"`
}

type CacheStatus struct {
	Enabled            bool           `json:"enabled"`
	LimitBytes         int64          `json:"limit_bytes"`
	UsedBytes          int64          `json:"used_bytes"`
	Files              int            `json:"files"`
	TranscodeUsedBytes int64          `json:"transcode_used_bytes"`
	TranscodeFiles     int            `json:"transcode_files"`
	Prefetch           PrefetchStatus `json:"prefetch"`
}
