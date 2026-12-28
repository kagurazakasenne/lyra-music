package store

import (
	"context"
	"database/sql"
	"sort"
	"strings"
)

type TrackRecord struct {
	Path           string
	Title          string
	Artist         string
	ArtistID       *int64
	Album          string
	AlbumID        *int64
	AlbumArtist    string
	Genre          string
	GenreID        *int64
	FolderID       *int64
	Year           int
	TrackNo        int
	DiscNo         int
	DurationMS     int64
	Format         string
	Codec          string
	Container      string
	Bitrate        int
	SampleRate     int
	Channels       int
	BitDepth       int
	FileSize       int64
	FileMtime      int64
	CoverID        *int64
	Lyrics         string
	LyricsSource   string
	LyricsSynced   bool
	NeedsTranscode bool
	ScanID         int64
	AddedAt        int64
	UpdatedAt      int64
}

func (s *Store) BeginScanTx(ctx context.Context) (*sql.Tx, error) {
	return s.DB.BeginTx(ctx, nil)
}

func (s *Store) UpsertFolder(ctx context.Context, tx *sql.Tx, path, parentPath, name string, scanID, now int64) (int64, error) {
	var id int64
	err := tx.QueryRowContext(ctx,
		`INSERT INTO folders(path, parent_path, name, cover_id, direct_count, total_count, scan_id, created_at)
		 VALUES(?,?,?,NULL,0,0,?,?)
		 ON CONFLICT(path) DO UPDATE SET name=excluded.name, parent_path=excluded.parent_path, scan_id=excluded.scan_id, cover_id=NULL
		 RETURNING id`, path, parentPath, name, scanID, now).Scan(&id)
	return id, err
}

func (s *Store) SetFolderCover(ctx context.Context, tx *sql.Tx, folderID, coverID int64) error {
	_, err := tx.ExecContext(ctx, `UPDATE folders SET cover_id=? WHERE id=?`, coverID, folderID)
	return err
}

func (s *Store) UpsertArtist(ctx context.Context, tx *sql.Tx, name string, scanID int64) (int64, error) {
	var id int64
	err := tx.QueryRowContext(ctx,
		`INSERT INTO artists(name, scan_id) VALUES(?,?)
		 ON CONFLICT(name) DO UPDATE SET scan_id=excluded.scan_id RETURNING id`, name, scanID).Scan(&id)
	return id, err
}

func (s *Store) UpsertGenre(ctx context.Context, tx *sql.Tx, name string, scanID int64) (int64, string, error) {
	var id int64
	var canonical string
	err := tx.QueryRowContext(ctx,
		`INSERT INTO genres(name, scan_id) VALUES(?,?)
		 ON CONFLICT(name) DO UPDATE SET scan_id=excluded.scan_id RETURNING id, name`, name, scanID).Scan(&id, &canonical)
	return id, canonical, err
}

func (s *Store) UpsertAlbum(ctx context.Context, tx *sql.Tx, key, title, albumArtist string, artistID *int64, year int, coverID *int64, scanID, now int64) (int64, error) {
	var id int64
	err := tx.QueryRowContext(ctx,
		`INSERT INTO albums(album_key, title, album_artist, artist_id, year, cover_id, scan_id, created_at)
		 VALUES(?,?,?,?,?,?,?,?)
		 ON CONFLICT(album_key) DO UPDATE SET title=excluded.title, album_artist=excluded.album_artist,
		   artist_id=excluded.artist_id, year=excluded.year, cover_id=excluded.cover_id, scan_id=excluded.scan_id
		 RETURNING id`, key, title, albumArtist, artistID, year, coverID, scanID, now).Scan(&id)
	return id, err
}

func (s *Store) TrackIDByPath(ctx context.Context, tx *sql.Tx, path string) (int64, bool, error) {
	var id int64
	err := tx.QueryRowContext(ctx, `SELECT id FROM tracks WHERE path=?`, path).Scan(&id)
	if err == sql.ErrNoRows {
		return 0, false, nil
	}
	if err != nil {
		return 0, false, err
	}
	return id, true, nil
}

func (s *Store) UpsertTrack(ctx context.Context, tx *sql.Tx, r TrackRecord) error {
	_, err := tx.ExecContext(ctx,
		`INSERT INTO tracks(
			path, title, artist, artist_id, album, album_id, album_artist, genre, genre_id, folder_id,
			year, track_no, disc_no, duration_ms, format, codec, container, bitrate, sample_rate, channels,
			bit_depth, file_size, file_mtime, cover_id, lyrics, lyrics_source, lyrics_synced, needs_transcode,
			scan_id, added_at, updated_at
		) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
		ON CONFLICT(path) DO UPDATE SET
			title=excluded.title, artist=excluded.artist, artist_id=excluded.artist_id, album=excluded.album,
			album_id=excluded.album_id, album_artist=excluded.album_artist, genre=excluded.genre,
			genre_id=excluded.genre_id, folder_id=excluded.folder_id, year=excluded.year, track_no=excluded.track_no,
			disc_no=excluded.disc_no, duration_ms=excluded.duration_ms, format=excluded.format, codec=excluded.codec,
			container=excluded.container, bitrate=excluded.bitrate, sample_rate=excluded.sample_rate,
			channels=excluded.channels, bit_depth=excluded.bit_depth, file_size=excluded.file_size,
			file_mtime=excluded.file_mtime, cover_id=excluded.cover_id, lyrics=excluded.lyrics,
			lyrics_source=excluded.lyrics_source, lyrics_synced=excluded.lyrics_synced,
			needs_transcode=excluded.needs_transcode, scan_id=excluded.scan_id, updated_at=excluded.updated_at`,
		r.Path, r.Title, r.Artist, r.ArtistID, r.Album, r.AlbumID, r.AlbumArtist, r.Genre, r.GenreID, r.FolderID,
		r.Year, r.TrackNo, r.DiscNo, r.DurationMS, r.Format, r.Codec, r.Container, r.Bitrate, r.SampleRate, r.Channels,
		r.BitDepth, r.FileSize, r.FileMtime, r.CoverID, r.Lyrics, r.LyricsSource, boolInt(r.LyricsSynced), boolInt(r.NeedsTranscode),
		r.ScanID, r.AddedAt, r.UpdatedAt)
	return err
}

func boolInt(b bool) int {
	if b {
		return 1
	}
	return 0
}

type folderRow struct {
	id         int64
	path       string
	parentPath string
	name       string
	coverID    *int64
	direct     int
	total      int
	effective  *int64
}

// FinalizeScan removes rows that were not touched by this scan, rebuilds folder
// aggregates and cover fallbacks, and reports orphaned cover files for deletion.
func (s *Store) FinalizeScan(ctx context.Context, tx *sql.Tx, scanID int64) (removed int64, orphanCovers []string, err error) {
	res, err := tx.ExecContext(ctx, `DELETE FROM tracks WHERE scan_id <> ?`, scanID)
	if err != nil {
		return 0, nil, err
	}
	removed, _ = res.RowsAffected()

	for _, q := range []string{
		`DELETE FROM albums WHERE scan_id <> ?`,
		`DELETE FROM genres WHERE scan_id <> ? AND NOT EXISTS (SELECT 1 FROM tracks t WHERE t.genre_id = genres.id)`,
		`DELETE FROM artists WHERE scan_id <> ? AND NOT EXISTS (SELECT 1 FROM tracks t WHERE t.artist_id = artists.id) AND NOT EXISTS (SELECT 1 FROM albums a WHERE a.artist_id = artists.id)`,
		`DELETE FROM folders WHERE scan_id <> ?`,
	} {
		if _, err := tx.ExecContext(ctx, q, scanID); err != nil {
			return 0, nil, err
		}
	}

	if _, err := tx.ExecContext(ctx, `UPDATE albums SET
		track_count = (SELECT COUNT(*) FROM tracks t WHERE t.album_id = albums.id),
		duration_ms = (SELECT COALESCE(SUM(t.duration_ms),0) FROM tracks t WHERE t.album_id = albums.id),
		cover_id = COALESCE(cover_id, (SELECT t.cover_id FROM tracks t WHERE t.album_id = albums.id AND t.cover_id IS NOT NULL ORDER BY t.disc_no, t.track_no, t.id LIMIT 1))`); err != nil {
		return 0, nil, err
	}

	if err := s.rebuildFolders(ctx, tx); err != nil {
		return 0, nil, err
	}

	rows, err := tx.QueryContext(ctx, `DELETE FROM covers WHERE id NOT IN (
		SELECT cover_id FROM tracks WHERE cover_id IS NOT NULL
		UNION SELECT cover_id FROM albums WHERE cover_id IS NOT NULL
		UNION SELECT cover_id FROM folders WHERE cover_id IS NOT NULL
	) RETURNING file_name`)
	if err != nil {
		return 0, nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var name string
		if err := rows.Scan(&name); err != nil {
			return 0, nil, err
		}
		orphanCovers = append(orphanCovers, name)
	}
	if err := rows.Err(); err != nil {
		return 0, nil, err
	}
	return removed, orphanCovers, nil
}

func (s *Store) rebuildFolders(ctx context.Context, tx *sql.Tx) error {
	rows, err := tx.QueryContext(ctx, `SELECT id, path, parent_path, name, cover_id FROM folders`)
	if err != nil {
		return err
	}
	defer rows.Close()
	byID := map[int64]*folderRow{}
	rootID := int64(0)
	for rows.Next() {
		f := &folderRow{}
		var cover sql.NullInt64
		if err := rows.Scan(&f.id, &f.path, &f.parentPath, &f.name, &cover); err != nil {
			return err
		}
		if cover.Valid {
			v := cover.Int64
			f.coverID = &v
		}
		byID[f.id] = f
		if f.path == "" {
			rootID = f.id
		}
	}
	if err := rows.Err(); err != nil {
		return err
	}

	// Direct counts.
	dr, err := tx.QueryContext(ctx, `SELECT folder_id, COUNT(*) FROM tracks WHERE folder_id IS NOT NULL GROUP BY folder_id`)
	if err != nil {
		return err
	}
	for dr.Next() {
		var fid int64
		var n int
		if err := dr.Scan(&fid, &n); err != nil {
			dr.Close()
			return err
		}
		if f := byID[fid]; f != nil {
			f.direct = n
		}
	}
	if err := dr.Err(); err != nil {
		dr.Close()
		return err
	}
	dr.Close()

	// First direct track cover for each folder (fallback 1).
	fr, err := tx.QueryContext(ctx, `SELECT folder_id, cover_id FROM tracks
		WHERE folder_id IS NOT NULL AND cover_id IS NOT NULL ORDER BY folder_id, disc_no, track_no, id`)
	if err != nil {
		return err
	}
	firstCover := map[int64]*int64{}
	for fr.Next() {
		var fid, cid int64
		if err := fr.Scan(&fid, &cid); err != nil {
			fr.Close()
			return err
		}
		if _, ok := firstCover[fid]; !ok {
			v := cid
			firstCover[fid] = &v
		}
	}
	if err := fr.Err(); err != nil {
		fr.Close()
		return err
	}
	fr.Close()

	children := map[string][]*folderRow{}
	for _, f := range byID {
		if f.id == rootID {
			continue
		}
		children[f.parentPath] = append(children[f.parentPath], f)
	}
	for k := range children {
		sort.SliceStable(children[k], func(i, j int) bool {
			return strings.ToLower(children[k][i].name) < strings.ToLower(children[k][j].name)
		})
	}

	all := make([]*folderRow, 0, len(byID))
	for _, f := range byID {
		all = append(all, f)
	}
	sort.SliceStable(all, func(i, j int) bool {
		di, dj := strings.Count(all[i].path, "/"), strings.Count(all[j].path, "/")
		if all[i].path == "" {
			di = -1
		}
		if all[j].path == "" {
			dj = -1
		}
		if di != dj {
			return di > dj
		}
		return all[i].path > all[j].path
	})

	for _, f := range all {
		total := f.direct
		for _, c := range children[f.path] {
			total += c.total
		}
		f.total = total
		if f.coverID != nil {
			v := *f.coverID
			f.effective = &v
		} else if c := firstCover[f.id]; c != nil {
			v := *c
			f.effective = &v
		} else {
			for _, ch := range children[f.path] {
				if ch.effective != nil {
					v := *ch.effective
					f.effective = &v
					break
				}
			}
		}
		if _, err := tx.ExecContext(ctx, `UPDATE folders SET direct_count=?, total_count=?, cover_id=? WHERE id=?`,
			f.direct, f.total, f.effective, f.id); err != nil {
			return err
		}
	}
	return nil
}
