package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"time"

	"lyra/internal/model"
)

const trackCols = `t.id, t.path, t.title, t.artist, t.artist_id, t.album, t.album_id, t.album_artist,
	t.genre, t.genre_id, t.folder_id, COALESCE(fo.path,''), t.year, t.track_no, t.disc_no, t.duration_ms,
	t.format, t.codec, t.container, t.bitrate, t.sample_rate, t.channels, t.bit_depth, t.file_size,
	t.cover_id, (t.lyrics <> '') AS has_lyrics, t.needs_transcode, (fav.track_id IS NOT NULL) AS favorite, fav.category_id`

const trackFrom = `FROM tracks t
	LEFT JOIN folders fo ON fo.id = t.folder_id
	LEFT JOIN favorites fav ON fav.track_id = t.id AND fav.user_id = ? `

func CoverURL(id *int64) string {
	if id == nil {
		return ""
	}
	return "/api/covers/" + strconv.FormatInt(*id, 10)
}

func scanTrack(sc interface{ Scan(...any) error }) (model.Track, error) {
	var t model.Track
	var artistID, albumID, genreID, folderID, coverID, categoryID sql.NullInt64
	var hasLyrics, favorite bool
	err := sc.Scan(
		&t.ID, &t.FilePath, &t.Title, &t.Artist, &artistID, &t.Album, &albumID, &t.AlbumArtist,
		&t.Genre, &genreID, &folderID, &t.FolderPath, &t.Year, &t.TrackNo, &t.DiscNo, &t.DurationMS,
		&t.Format, &t.Codec, &t.Container, &t.Bitrate, &t.SampleRate, &t.Channels, &t.BitDepth, &t.FileSize,
		&coverID, &hasLyrics, &t.NeedsTranscode, &favorite, &categoryID,
	)
	if err != nil {
		return t, err
	}
	if artistID.Valid {
		v := artistID.Int64
		t.ArtistID = &v
	}
	if albumID.Valid {
		v := albumID.Int64
		t.AlbumID = &v
	}
	if genreID.Valid {
		v := genreID.Int64
		t.GenreID = &v
	}
	if folderID.Valid {
		v := folderID.Int64
		t.FolderID = &v
	}
	if coverID.Valid {
		v := coverID.Int64
		t.CoverID = &v
		t.CoverURL = CoverURL(&v)
	}
	t.HasLyrics = hasLyrics
	t.Favorite = favorite
	if categoryID.Valid {
		v := categoryID.Int64
		t.CategoryID = &v
	}
	return t, nil
}

func (s *Store) queryTracks(ctx context.Context, userID int64, tail string, args ...any) ([]model.Track, error) {
	all := append([]any{userID}, args...)
	rows, err := s.DB.QueryContext(ctx, `SELECT `+trackCols+` `+trackFrom+tail, all...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Track, 0)
	for rows.Next() {
		t, err := scanTrack(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, t)
	}
	return out, rows.Err()
}

func (s *Store) CountTracks(ctx context.Context) (int64, error) {
	var n int64
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM tracks`).Scan(&n)
	return n, err
}

func (s *Store) ListTracks(ctx context.Context, userID int64, sort string, limit, offset int) ([]model.Track, int64, error) {
	order := `t.title COLLATE NOCASE, t.artist COLLATE NOCASE, t.id`
	switch sort {
	case "artist":
		order = `t.artist COLLATE NOCASE, t.album COLLATE NOCASE, t.disc_no, t.track_no, t.title COLLATE NOCASE`
	case "album":
		order = `t.album COLLATE NOCASE, t.disc_no, t.track_no, t.title COLLATE NOCASE`
	case "added":
		order = `t.added_at DESC, t.id DESC`
	case "duration":
		order = `t.duration_ms, t.title COLLATE NOCASE`
	}
	if offset < 0 {
		offset = 0
	}
	if limit <= 0 {
		limit = -1
	}
	total, err := s.CountTracks(ctx)
	if err != nil {
		return nil, 0, err
	}
	tracks, err := s.queryTracks(ctx, userID, `ORDER BY `+order+` LIMIT ? OFFSET ?`, limit, offset)
	return tracks, total, err
}

func (s *Store) TrackExists(ctx context.Context, id int64) (bool, error) {
	var n int
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM tracks WHERE id=?`, id).Scan(&n)
	return n > 0, err
}

func (s *Store) GetTrackDetail(ctx context.Context, userID, id int64) (model.TrackDetail, error) {
	tracks, err := s.queryTracks(ctx, userID, `WHERE t.id=?`, id)
	if err != nil {
		return model.TrackDetail{}, err
	}
	if len(tracks) == 0 {
		return model.TrackDetail{}, ErrNotFound
	}
	d := model.TrackDetail{Track: tracks[0]}
	var synced int
	err = s.DB.QueryRowContext(ctx,
		`SELECT lyrics, lyrics_source, lyrics_synced, added_at FROM tracks WHERE id=?`, id).
		Scan(&d.Lyrics, &d.LyricsSource, &synced, &d.AddedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return model.TrackDetail{}, ErrNotFound
	}
	if err != nil {
		return model.TrackDetail{}, err
	}
	d.LyricsSynced = synced != 0
	return d, nil
}

func (s *Store) GetTrackFile(ctx context.Context, id int64) (model.TrackFile, error) {
	var f model.TrackFile
	var coverID sql.NullInt64
	err := s.DB.QueryRowContext(ctx,
		`SELECT id, path, title, artist, format, codec, container, needs_transcode, file_mtime, file_size, duration_ms, cover_id
		 FROM tracks WHERE id=?`, id).
		Scan(&f.ID, &f.RelPath, &f.Title, &f.Artist, &f.Format, &f.Codec, &f.Container, &f.NeedsTranscode, &f.FileMtime, &f.FileSize, &f.DurationMS, &coverID)
	if errors.Is(err, sql.ErrNoRows) {
		return f, ErrNotFound
	}
	if coverID.Valid {
		v := coverID.Int64
		f.CoverURL = CoverURL(&v)
	}
	return f, err
}

const trackFileCols = `id, path, title, artist, format, codec, container, needs_transcode, file_mtime, file_size, duration_ms, cover_id`

func scanTrackFiles(rows *sql.Rows) ([]model.TrackFile, error) {
	defer rows.Close()
	out := make([]model.TrackFile, 0, 32)
	for rows.Next() {
		var f model.TrackFile
		var coverID sql.NullInt64
		if err := rows.Scan(&f.ID, &f.RelPath, &f.Title, &f.Artist, &f.Format, &f.Codec, &f.Container,
			&f.NeedsTranscode, &f.FileMtime, &f.FileSize, &f.DurationMS, &coverID); err != nil {
			return nil, err
		}
		if coverID.Valid {
			v := coverID.Int64
			f.CoverURL = CoverURL(&v)
		}
		out = append(out, f)
	}
	return out, rows.Err()
}

func (s *Store) queryTrackFiles(ctx context.Context, where string, args ...any) ([]model.TrackFile, error) {
	rows, err := s.DB.QueryContext(ctx, `SELECT `+trackFileCols+` FROM tracks `+where, args...)
	if err != nil {
		return nil, err
	}
	return scanTrackFiles(rows)
}

// TrackFilesByIDs returns stream metadata for the given track ids (max 500).
func (s *Store) TrackFilesByIDs(ctx context.Context, ids []int64) ([]model.TrackFile, error) {
	if len(ids) == 0 {
		return []model.TrackFile{}, nil
	}
	if len(ids) > 500 {
		ids = ids[:500]
	}
	ph := make([]string, len(ids))
	args := make([]any, len(ids))
	for i, id := range ids {
		ph[i] = "?"
		args[i] = id
	}
	return s.queryTrackFiles(ctx, `WHERE id IN (`+strings.Join(ph, ",")+`) ORDER BY id`, args...)
}

// TrackFilesAll returns every track's stream metadata, used for SSD prefetch.
func (s *Store) TrackFilesAll(ctx context.Context) ([]model.TrackFile, error) {
	return s.queryTrackFiles(ctx, `ORDER BY id`)
}

func (s *Store) TrackFilesFavorites(ctx context.Context, userID int64) ([]model.TrackFile, error) {
	return s.queryTrackFiles(ctx,
		`WHERE id IN (SELECT track_id FROM favorites WHERE user_id=?) ORDER BY id`, userID)
}

func (s *Store) TrackFilesRecent(ctx context.Context, userID int64, limit int) ([]model.TrackFile, error) {
	if limit <= 0 {
		limit = 200
	}
	return s.queryTrackFiles(ctx,
		`WHERE id IN (SELECT track_id FROM recent_plays WHERE user_id=? ORDER BY last_played_at DESC LIMIT ?) ORDER BY id`,
		userID, limit)
}

// CountTracksByPathPrefix counts tracks below a virtual folder prefix.
func (s *Store) CountTracksByPathPrefix(ctx context.Context, prefix string) (int64, error) {
	var n int64
	if prefix == "" {
		err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM tracks`).Scan(&n)
		return n, err
	}
	esc := strings.NewReplacer(`\`, `\\`, `%`, `\%`, `_`, `\_`).Replace(prefix)
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM tracks WHERE path LIKE ? ESCAPE '\'`, esc+"/%").Scan(&n)
	return n, err
}

func (s *Store) ListAlbumTracks(ctx context.Context, userID, albumID int64) ([]model.Track, error) {
	return s.queryTracks(ctx, userID,
		`WHERE t.album_id=? ORDER BY t.disc_no, t.track_no, t.title COLLATE NOCASE, t.id`, albumID)
}

func (s *Store) ListArtistTracks(ctx context.Context, userID, artistID int64) ([]model.Track, error) {
	return s.queryTracks(ctx, userID,
		`LEFT JOIN albums al ON al.id = t.album_id
		 WHERE t.artist_id=? OR al.artist_id=?
		 ORDER BY COALESCE(al.year,0), al.title COLLATE NOCASE, t.disc_no, t.track_no, t.title COLLATE NOCASE, t.id`,
		artistID, artistID)
}

func (s *Store) ListGenreTracks(ctx context.Context, userID, genreID int64) ([]model.Track, error) {
	return s.queryTracks(ctx, userID,
		`WHERE t.genre_id=? ORDER BY t.artist COLLATE NOCASE, t.album COLLATE NOCASE, t.disc_no, t.track_no, t.title COLLATE NOCASE`,
		genreID)
}

func (s *Store) ListFolderDirectTracks(ctx context.Context, userID, folderID int64) ([]model.Track, error) {
	return s.queryTracks(ctx, userID, `WHERE t.folder_id=? ORDER BY t.path COLLATE NOCASE, t.id`, folderID)
}

func (s *Store) ListFolderTracks(ctx context.Context, userID, folderID int64) ([]model.Track, error) {
	// The recursive CTE walks the folder subtree. Playback order follows folder path,
	// then disc/track number, so playing a parent folder is deterministic.
	return s.queryTracks(ctx, userID,
		`WHERE t.folder_id IN (
			WITH RECURSIVE sub(id, path) AS (
				SELECT id, path FROM folders WHERE id=?
				UNION ALL
				SELECT f.id, f.path FROM folders f JOIN sub ON f.parent_path = sub.path AND f.path <> sub.path
			) SELECT id FROM sub
		 )
		 ORDER BY (SELECT path FROM folders WHERE id=t.folder_id) COLLATE NOCASE, t.disc_no, t.track_no, t.path COLLATE NOCASE, t.id`,
		folderID)
}

func (s *Store) ListFavoriteTracks(ctx context.Context, userID int64, limit int) ([]model.Track, error) {
	if limit <= 0 {
		limit = -1
	}
	return s.queryTracks(ctx, userID,
		`WHERE fav.track_id IS NOT NULL ORDER BY fav.created_at DESC, t.id DESC LIMIT ?`, limit)
}

func (s *Store) ListRecentTracks(ctx context.Context, userID int64, limit int) ([]model.Track, error) {
	if limit <= 0 {
		limit = 20
	}
	return s.queryTracks(ctx, userID,
		`JOIN recent_plays rp ON rp.track_id = t.id AND rp.user_id=?
		 ORDER BY rp.last_played_at DESC, t.id DESC LIMIT ?`, userID, limit)
}

func (s *Store) FavoriteIDs(ctx context.Context, userID int64) ([]int64, error) {
	rows, err := s.DB.QueryContext(ctx, `SELECT track_id FROM favorites WHERE user_id=? ORDER BY created_at DESC`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]int64, 0)
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}

// AddFavorite hearts a track. A non-nil categoryID files it in that category
// (also moving an already hearted track); nil / 0 files it under the default
// category, keeping any existing category when the track is already hearted.
func (s *Store) AddFavorite(ctx context.Context, userID, trackID int64, categoryID *int64) error {
	ok, err := s.TrackExists(ctx, trackID)
	if err != nil {
		return err
	}
	if !ok {
		return ErrNotFound
	}
	categoryID = normalizeCategoryID(categoryID)
	if categoryID != nil {
		owned, err := s.categoryOwned(ctx, userID, *categoryID)
		if err != nil {
			return err
		}
		if !owned {
			return ErrCategoryNotFound
		}
		_, err = s.DB.ExecContext(ctx,
			`INSERT INTO favorites(user_id, track_id, category_id, created_at) VALUES(?,?,?,?)
			 ON CONFLICT(user_id, track_id) DO UPDATE SET category_id=excluded.category_id`,
			userID, trackID, *categoryID, time.Now().Unix())
		return err
	}
	_, err = s.DB.ExecContext(ctx,
		`INSERT INTO favorites(user_id, track_id, created_at) VALUES(?,?,?) ON CONFLICT(user_id, track_id) DO NOTHING`,
		userID, trackID, time.Now().Unix())
	return err
}

func (s *Store) RemoveFavorite(ctx context.Context, userID, trackID int64) error {
	_, err := s.DB.ExecContext(ctx, `DELETE FROM favorites WHERE user_id=? AND track_id=?`, userID, trackID)
	return err
}

func (s *Store) RecordPlay(ctx context.Context, userID, trackID int64) error {
	ok, err := s.TrackExists(ctx, trackID)
	if err != nil {
		return err
	}
	if !ok {
		return ErrNotFound
	}
	// Millisecond precision keeps "most recent first" exact even when a user
	// skips through several tracks within the same second.
	now := time.Now().UnixMilli()
	_, err = s.DB.ExecContext(ctx,
		`INSERT INTO recent_plays(user_id, track_id, last_played_at, play_count) VALUES(?,?,?,1)
		 ON CONFLICT(user_id, track_id) DO UPDATE SET last_played_at=excluded.last_played_at, play_count=recent_plays.play_count+1`,
		userID, trackID, now)
	return err
}

// Roam returns a random batch, preferring tracks that are not in the recent history.
func (s *Store) Roam(ctx context.Context, userID int64, limit int) ([]model.Track, error) {
	if limit <= 0 || limit > 100 {
		limit = 30
	}
	seen := map[int64]bool{}
	out := make([]model.Track, 0, limit)
	excludeRecent := `AND t.id NOT IN (SELECT track_id FROM recent_plays WHERE user_id=? ORDER BY last_played_at DESC LIMIT 60)`
	part, err := s.queryTracks(ctx, userID, `WHERE 1=1 `+excludeRecent+` ORDER BY RANDOM() LIMIT ?`, userID, limit)
	if err != nil {
		return nil, err
	}
	for _, t := range part {
		seen[t.ID] = true
		out = append(out, t)
	}
	if len(out) < limit {
		need := limit - len(out)
		rest, err := s.queryTracks(ctx, userID, `WHERE 1=1 `+excludeRecent+` ORDER BY RANDOM() LIMIT ?`, userID, need+len(seen))
		if err != nil {
			return nil, err
		}
		for _, t := range rest {
			if len(out) >= limit {
				break
			}
			if !seen[t.ID] {
				seen[t.ID] = true
				out = append(out, t)
			}
		}
	}
	if len(out) < limit {
		rest, err := s.queryTracks(ctx, userID, `ORDER BY RANDOM() LIMIT ?`, limit)
		if err != nil {
			return nil, err
		}
		for _, t := range rest {
			if len(out) >= limit {
				break
			}
			if !seen[t.ID] {
				seen[t.ID] = true
				out = append(out, t)
			}
		}
	}
	return out, nil
}

// ---------- Albums ----------

const albumCols = `a.id, a.title, a.album_artist, a.artist_id, a.year, a.cover_id, a.track_count, a.duration_ms, a.created_at,
	COALESCE((SELECT g.name FROM tracks t JOIN genres g ON g.id=t.genre_id WHERE t.album_id=a.id GROUP BY g.id ORDER BY COUNT(*) DESC LIMIT 1), '')`

func scanAlbum(sc interface{ Scan(...any) error }, extra ...any) (model.Album, error) {
	var a model.Album
	var artistID, coverID sql.NullInt64
	args := []any{&a.ID, &a.Title, &a.AlbumArtist, &artistID, &a.Year, &coverID, &a.TrackCount, &a.DurationMS, &a.CreatedAt, &a.Genre}
	args = append(args, extra...)
	err := sc.Scan(args...)
	if err != nil {
		return a, err
	}
	if artistID.Valid {
		v := artistID.Int64
		a.ArtistID = &v
	}
	if coverID.Valid {
		v := coverID.Int64
		a.CoverID = &v
		a.CoverURL = CoverURL(&v)
	}
	return a, nil
}

func (s *Store) queryAlbums(ctx context.Context, tail string, args ...any) ([]model.Album, error) {
	rows, err := s.DB.QueryContext(ctx, `SELECT `+albumCols+` FROM albums a `+tail, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Album, 0)
	for rows.Next() {
		a, err := scanAlbum(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

func (s *Store) CountAlbums(ctx context.Context) (int64, error) {
	var n int64
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM albums`).Scan(&n)
	return n, err
}

func (s *Store) ListAlbums(ctx context.Context, sort string, limit, offset int) ([]model.Album, int64, error) {
	order := `COALESCE((SELECT MAX(t.added_at) FROM tracks t WHERE t.album_id=a.id), a.created_at) DESC, a.id DESC`
	switch sort {
	case "title":
		order = `a.title COLLATE NOCASE, a.album_artist COLLATE NOCASE`
	case "artist":
		order = `a.album_artist COLLATE NOCASE, a.year DESC, a.title COLLATE NOCASE`
	case "year":
		order = `a.year DESC, a.title COLLATE NOCASE`
	}
	if limit <= 0 {
		limit = -1
	}
	if offset < 0 {
		offset = 0
	}
	total, err := s.CountAlbums(ctx)
	if err != nil {
		return nil, 0, err
	}
	albums, err := s.queryAlbums(ctx, `ORDER BY `+order+` LIMIT ? OFFSET ?`, limit, offset)
	return albums, total, err
}

func (s *Store) GetAlbum(ctx context.Context, id int64) (model.Album, error) {
	albums, err := s.queryAlbums(ctx, `WHERE a.id=?`, id)
	if err != nil {
		return model.Album{}, err
	}
	if len(albums) == 0 {
		return model.Album{}, ErrNotFound
	}
	return albums[0], nil
}

func (s *Store) ListAlbumsByArtist(ctx context.Context, artistID int64) ([]model.Album, error) {
	return s.queryAlbums(ctx,
		`WHERE a.artist_id=? OR EXISTS (SELECT 1 FROM tracks t WHERE t.album_id=a.id AND t.artist_id=?)
		 ORDER BY a.year DESC, a.title COLLATE NOCASE, a.id`, artistID, artistID)
}

func (s *Store) ListRecentAlbums(ctx context.Context, limit int) ([]model.Album, error) {
	if limit <= 0 {
		limit = -1
	}
	return s.queryAlbums(ctx,
		`ORDER BY COALESCE((SELECT MAX(t.added_at) FROM tracks t WHERE t.album_id=a.id), a.created_at) DESC, a.id DESC LIMIT ?`, limit)
}

// ---------- Artists ----------

const artistCols = `ar.id, ar.name,
	(SELECT COUNT(*) FROM albums a WHERE a.artist_id=ar.id),
	(SELECT COUNT(DISTINCT t.id) FROM tracks t LEFT JOIN albums a ON a.id=t.album_id WHERE t.artist_id=ar.id OR a.artist_id=ar.id),
	COALESCE(
		(SELECT a.cover_id FROM albums a WHERE a.artist_id=ar.id AND a.cover_id IS NOT NULL ORDER BY a.year DESC, a.id LIMIT 1),
		(SELECT t.cover_id FROM tracks t WHERE t.artist_id=ar.id AND t.cover_id IS NOT NULL ORDER BY t.added_at DESC, t.id LIMIT 1)
	)`

const artistExists = `(EXISTS (SELECT 1 FROM albums a WHERE a.artist_id=ar.id) OR EXISTS (SELECT 1 FROM tracks t WHERE t.artist_id=ar.id))`

func scanArtist(sc interface{ Scan(...any) error }) (model.Artist, error) {
	var a model.Artist
	var coverID sql.NullInt64
	err := sc.Scan(&a.ID, &a.Name, &a.AlbumCount, &a.TrackCount, &coverID)
	if err != nil {
		return a, err
	}
	if coverID.Valid {
		v := coverID.Int64
		a.CoverID = &v
		a.CoverURL = CoverURL(&v)
	}
	return a, nil
}

func (s *Store) queryArtists(ctx context.Context, tail string, args ...any) ([]model.Artist, error) {
	rows, err := s.DB.QueryContext(ctx, `SELECT `+artistCols+` FROM artists ar `+tail, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Artist, 0)
	for rows.Next() {
		a, err := scanArtist(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

func (s *Store) CountArtists(ctx context.Context) (int64, error) {
	var n int64
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM artists`).Scan(&n)
	return n, err
}

func (s *Store) ListArtists(ctx context.Context, limit, offset int) ([]model.Artist, int64, error) {
	if limit <= 0 {
		limit = -1
	}
	if offset < 0 {
		offset = 0
	}
	total, err := s.CountArtists(ctx)
	if err != nil {
		return nil, 0, err
	}
	artists, err := s.queryArtists(ctx, `ORDER BY ar.name COLLATE NOCASE LIMIT ? OFFSET ?`, limit, offset)
	return artists, total, err
}

func (s *Store) GetArtist(ctx context.Context, id int64) (model.Artist, error) {
	artists, err := s.queryArtists(ctx, `WHERE ar.id=?`, id)
	if err != nil {
		return model.Artist{}, err
	}
	if len(artists) == 0 {
		return model.Artist{}, ErrNotFound
	}
	return artists[0], nil
}

func (s *Store) ListFavoriteArtists(ctx context.Context, userID int64, limit int) ([]model.Artist, error) {
	if limit <= 0 {
		limit = -1
	}
	return s.queryArtists(ctx,
		`WHERE EXISTS (
			SELECT 1 FROM tracks t LEFT JOIN albums a ON a.id=t.album_id
			JOIN favorites f ON f.track_id=t.id AND f.user_id=?
			WHERE t.artist_id=ar.id OR a.artist_id=ar.id
		 )
		 ORDER BY (SELECT MAX(f2.created_at) FROM tracks t2 LEFT JOIN albums a2 ON a2.id=t2.album_id
		           JOIN favorites f2 ON f2.track_id=t2.id AND f2.user_id=?
		           WHERE t2.artist_id=ar.id OR a2.artist_id=ar.id) DESC, ar.name COLLATE NOCASE
		 LIMIT ?`, userID, userID, limit)
}

// ---------- Genres ----------

const genreCols = `g.id, g.name,
	(SELECT COUNT(*) FROM tracks t WHERE t.genre_id=g.id),
	(SELECT t.cover_id FROM tracks t WHERE t.genre_id=g.id AND t.cover_id IS NOT NULL ORDER BY t.added_at DESC, t.id LIMIT 1)`

func scanGenre(sc interface{ Scan(...any) error }) (model.Genre, error) {
	var g model.Genre
	var coverID sql.NullInt64
	err := sc.Scan(&g.ID, &g.Name, &g.TrackCount, &coverID)
	if err != nil {
		return g, err
	}
	if coverID.Valid {
		v := coverID.Int64
		g.CoverID = &v
		g.CoverURL = CoverURL(&v)
	}
	return g, nil
}

func (s *Store) queryGenres(ctx context.Context, tail string, args ...any) ([]model.Genre, error) {
	rows, err := s.DB.QueryContext(ctx, `SELECT `+genreCols+` FROM genres g `+tail, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Genre, 0)
	for rows.Next() {
		g, err := scanGenre(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, g)
	}
	return out, rows.Err()
}

func (s *Store) ListGenres(ctx context.Context) ([]model.Genre, error) {
	return s.queryGenres(ctx, `ORDER BY (SELECT COUNT(*) FROM tracks t WHERE t.genre_id=g.id) DESC, g.name COLLATE NOCASE`)
}

func (s *Store) GetGenre(ctx context.Context, id int64) (model.Genre, error) {
	genres, err := s.queryGenres(ctx, `WHERE g.id=?`, id)
	if err != nil {
		return model.Genre{}, err
	}
	if len(genres) == 0 {
		return model.Genre{}, ErrNotFound
	}
	return genres[0], nil
}

// ---------- Folders ----------

const folderCols = `f.id, f.path, f.name, f.parent_path, f.cover_id, f.direct_count, f.total_count,
	(SELECT COUNT(*) FROM folders c WHERE c.parent_path=f.path AND c.path<>f.path)`

func scanFolder(sc interface{ Scan(...any) error }, extra ...any) (model.Folder, error) {
	var f model.Folder
	var coverID sql.NullInt64
	args := []any{&f.ID, &f.Path, &f.Name, &f.ParentPath, &coverID, &f.DirectCount, &f.TotalCount, &f.ChildCount}
	args = append(args, extra...)
	err := sc.Scan(args...)
	if err != nil {
		return f, err
	}
	if coverID.Valid {
		v := coverID.Int64
		f.CoverID = &v
		f.CoverURL = CoverURL(&v)
	}
	return f, nil
}

func (s *Store) queryFolders(ctx context.Context, tail string, args ...any) ([]model.Folder, error) {
	rows, err := s.DB.QueryContext(ctx, `SELECT `+folderCols+` FROM folders f `+tail, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Folder, 0)
	for rows.Next() {
		f, err := scanFolder(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, f)
	}
	return out, rows.Err()
}

func (s *Store) GetRootFolder(ctx context.Context) (model.Folder, error) {
	fs, err := s.queryFolders(ctx, `WHERE f.path=''`)
	if err != nil {
		return model.Folder{}, err
	}
	if len(fs) == 0 {
		return model.Folder{}, ErrNotFound
	}
	return fs[0], nil
}

func (s *Store) GetFolder(ctx context.Context, id int64) (model.Folder, error) {
	fs, err := s.queryFolders(ctx, `WHERE f.id=?`, id)
	if err != nil {
		return model.Folder{}, err
	}
	if len(fs) == 0 {
		return model.Folder{}, ErrNotFound
	}
	return fs[0], nil
}

func (s *Store) ListChildFolders(ctx context.Context, parentPath string) ([]model.Folder, error) {
	// The root folder also stores parent_path='', so exclude the folder itself to
	// avoid listing the root as its own child.
	return s.queryFolders(ctx, `WHERE f.parent_path=? AND f.path<>? ORDER BY f.name COLLATE NOCASE, f.id`, parentPath, parentPath)
}

func (s *Store) FolderBreadcrumbs(ctx context.Context, folder model.Folder) ([]model.Breadcrumb, error) {
	rows, err := s.DB.QueryContext(ctx, `SELECT id, path, name, parent_path FROM folders`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	type node struct{ id int64; name, parent string }
	byPath := map[string]node{}
	for rows.Next() {
		var n node
		var path string
		if err := rows.Scan(&n.id, &path, &n.name, &n.parent); err != nil {
			return nil, err
		}
		byPath[path] = n
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	crumbs := make([]model.Breadcrumb, 0, 4)
	cur := folder.Path
	for {
		n, ok := byPath[cur]
		if !ok {
			break
		}
		crumbs = append(crumbs, model.Breadcrumb{ID: n.id, Name: n.name})
		if cur == "" {
			break
		}
		cur = n.parent
	}
	for i, j := 0, len(crumbs)-1; i < j; i, j = i+1, j-1 {
		crumbs[i], crumbs[j] = crumbs[j], crumbs[i]
	}
	return crumbs, nil
}

// ---------- Search ----------

func (s *Store) Search(ctx context.Context, userID int64, q string, limit int) (model.SearchResponse, error) {
	if limit <= 0 || limit > 50 {
		limit = 20
	}
	pat := LikePattern(q)
	res := model.SearchResponse{Query: q}
	var err error
	res.Tracks, err = s.queryTracks(ctx, userID,
		`WHERE (t.title LIKE ? ESCAPE '\' OR t.artist LIKE ? ESCAPE '\' OR t.album LIKE ? ESCAPE '\' OR t.genre LIKE ? ESCAPE '\')
		 ORDER BY (CASE WHEN t.title LIKE ? ESCAPE '\' THEN 0 ELSE 1 END), t.title COLLATE NOCASE, t.id LIMIT ?`,
		pat, pat, pat, pat, pat, limit)
	if err != nil {
		return res, err
	}
	res.Albums, err = s.queryAlbums(ctx,
		`WHERE a.title LIKE ? ESCAPE '\' OR a.album_artist LIKE ? ESCAPE '\'
		 ORDER BY (CASE WHEN a.title LIKE ? ESCAPE '\' THEN 0 ELSE 1 END), a.title COLLATE NOCASE LIMIT ?`,
		pat, pat, pat, limit)
	if err != nil {
		return res, err
	}
	res.Artists, err = s.queryArtists(ctx,
		`WHERE ar.name LIKE ? ESCAPE '\' ORDER BY ar.name COLLATE NOCASE LIMIT ?`, pat, limit)
	if err != nil {
		return res, err
	}
	res.Genres, err = s.queryGenres(ctx,
		`WHERE g.name LIKE ? ESCAPE '\' ORDER BY g.name COLLATE NOCASE LIMIT ?`, pat, limit)
	if err != nil {
		return res, err
	}
	res.Folders, err = s.queryFolders(ctx,
		`WHERE f.path <> '' AND (f.name LIKE ? ESCAPE '\' OR f.path LIKE ? ESCAPE '\')
		 ORDER BY (CASE WHEN f.name LIKE ? ESCAPE '\' THEN 0 ELSE 1 END), f.name COLLATE NOCASE LIMIT ?`,
		pat, pat, pat, limit)
	return res, err
}

// ---------- Stats & covers ----------

func (s *Store) LibraryStats(ctx context.Context, lastScanAt int64) (model.LibraryStats, error) {
	var st model.LibraryStats
	err := s.DB.QueryRowContext(ctx, `SELECT
		(SELECT COUNT(*) FROM tracks),
		(SELECT COUNT(*) FROM albums),
		(SELECT COUNT(*) FROM artists),
		(SELECT COUNT(*) FROM genres),
		(SELECT COUNT(*) FROM folders WHERE path <> ''),
		(SELECT COALESCE(SUM(duration_ms),0) FROM tracks),
		(SELECT COALESCE(SUM(file_size),0) FROM tracks)`).
		Scan(&st.Tracks, &st.Albums, &st.Artists, &st.Genres, &st.Folders, &st.TotalDuration, &st.TotalSize)
	if err != nil {
		return st, err
	}
	st.LastScanAt = lastScanAt
	st.Initialized = lastScanAt > 0
	return st, nil
}

func (s *Store) GetCover(ctx context.Context, id int64) (model.Cover, error) {
	var c model.Cover
	err := s.DB.QueryRowContext(ctx,
		`SELECT id, hash, file_name, width, height, bytes, created_at FROM covers WHERE id=?`, id).
		Scan(&c.ID, &c.Hash, &c.FileName, &c.Width, &c.Height, &c.Bytes, &c.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return c, ErrNotFound
	}
	return c, err
}

func (s *Store) CoverCount(ctx context.Context) (int64, error) {
	var n int64
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM covers`).Scan(&n)
	return n, err
}

func NotFound(err error) bool {
	return errors.Is(err, ErrNotFound) || errors.Is(err, sql.ErrNoRows)
}

func Wrap(prefix string, err error) error {
	if err == nil {
		return nil
	}
	return fmt.Errorf("%s: %w", prefix, err)
}
