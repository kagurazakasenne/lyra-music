package library

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"log/slog"
	"os"
	"path"
	"path/filepath"
	"runtime/debug"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"lyra/internal/config"
	"lyra/internal/model"
	"lyra/internal/store"
)

type dirMeta struct {
	images []string
	lrc    map[string]string
	txt    map[string]string
}

type audioEntry struct {
	abs string
	rel string
	dir string
	ext string
}

type Scanner struct {
	cfg    config.Config
	db     *store.Store
	covers *CoverStore
	mu     sync.Mutex
	status model.ScanStatus
}

func NewScanner(cfg config.Config, db *store.Store, covers *CoverStore) *Scanner {
	s := &Scanner{cfg: cfg, db: db, covers: covers}
	s.status = model.ScanStatus{Phase: "idle"}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if raw, err := db.GetMeta(ctx, "last_scan_summary"); err == nil {
		var st model.ScanStatus
		if json.Unmarshal([]byte(raw), &st) == nil {
			st.Running = false
			if st.Phase == "walking" || st.Phase == "probing" || st.Phase == "finalizing" {
				st.Phase = "idle"
			}
			s.status = st
		}
	}
	return s
}

func (s *Scanner) Status() model.ScanStatus {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.status
}

func (s *Scanner) Start() bool {
	s.mu.Lock()
	if s.status.Running {
		s.mu.Unlock()
		return false
	}
	now := time.Now().Unix()
	s.status = model.ScanStatus{Running: true, Phase: "walking", StartedAt: now, LastScanAt: s.status.LastScanAt}
	s.mu.Unlock()
	go s.run()
	return true
}

func (s *Scanner) update(fn func(*model.ScanStatus)) {
	s.mu.Lock()
	fn(&s.status)
	s.mu.Unlock()
}

func (s *Scanner) fail(err error) {
	slog.Error("scan failed", "error", err)
	s.update(func(st *model.ScanStatus) {
		st.Running = false
		st.Phase = "error"
		st.LastError = err.Error()
		st.FinishedAt = time.Now().Unix()
	})
	s.persistSummary()
}

func (s *Scanner) persistSummary() {
	st := s.Status()
	st.Running = false
	raw, _ := json.Marshal(st)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = s.db.SetMeta(ctx, "last_scan_summary", string(raw))
}

func (s *Scanner) run() {
	defer func() {
		if r := recover(); r != nil {
			s.fail(fmt.Errorf("扫描异常: %v", r))
		}
	}()
	ctx := context.Background()
	now := time.Now().Unix()
	scanID := time.Now().UnixNano()

	roots := LoadRoots(ctx, s.db, s.cfg.MusicDir)
	audio, dirs, err := s.walk(roots)
	if err != nil {
		s.fail(err)
		return
	}
	s.update(func(st *model.ScanStatus) {
		st.Phase = "probing"
		st.Total = len(audio)
		st.Processed = 0
	})
	slog.Info("scan started", "files", len(audio), "roots", roots.Paths())

	// Build the set of folders that must exist: every audio folder plus ancestors.
	needed := map[string]bool{"": true}
	for _, a := range audio {
		for d := a.dir; ; d = parentDir(d) {
			needed[d] = true
			if d == "" {
				break
			}
		}
	}

	// Prepare folder images before opening a write transaction (cover caching
	// writes to its own tables and must not contend with a long transaction).
	folderCovers := map[string]int64{}
	for dir := range needed {
		dm := dirs[dir]
		if dm == nil || len(dm.images) == 0 {
			continue
		}
		abs := chooseFolderImage(dm.images)
		if abs == "" {
			continue
		}
		st, err := os.Stat(abs)
		if err != nil {
			continue
		}
		relImg, ok := roots.Virtualize(abs)
		if !ok {
			continue
		}
		key := fmt.Sprintf("folder:%s:%d:%d", relImg, st.ModTime().UnixNano(), st.Size())
		id, err := s.covers.FromImageFile(ctx, abs, key)
		if err != nil {
			slog.Warn("folder cover failed", "path", relImg, "error", err)
			continue
		}
		folderCovers[dir] = id
	}

	folderIDs := map[string]int64{}
	tx, err := s.db.BeginScanTx(ctx)
	if err != nil {
		s.fail(err)
		return
	}
	// Create folders parents-first so SetFolderCover can run immediately.
	dirsSorted := make([]string, 0, len(needed))
	for d := range needed {
		dirsSorted = append(dirsSorted, d)
	}
	sort.Slice(dirsSorted, func(i, j int) bool {
		di, dj := pathDepth(dirsSorted[i]), pathDepth(dirsSorted[j])
		if di != dj {
			return di < dj
		}
		return dirsSorted[i] < dirsSorted[j]
	})
	for _, d := range dirsSorted {
		if _, err := ensureFolder(ctx, tx, s.db, d, scanID, now, folderIDs); err != nil {
			tx.Rollback()
			s.fail(err)
			return
		}
		if cid, ok := folderCovers[d]; ok {
			if err := s.db.SetFolderCover(ctx, tx, folderIDs[d], cid); err != nil {
				tx.Rollback()
				s.fail(err)
				return
			}
		}
	}
	if err := tx.Commit(); err != nil {
		s.fail(err)
		return
	}

	for i, a := range audio {
		if err := s.processTrack(ctx, scanID, now, a, dirs[a.dir], folderIDs[a.dir], folderCovers[a.dir], i+1, len(audio)); err != nil {
			if errors.Is(err, context.Canceled) {
				s.fail(err)
				return
			}
			slog.Warn("track skipped", "path", a.rel, "error", err)
			s.update(func(st *model.ScanStatus) {
				st.Processed++
				st.Failed++
			})
			continue
		}
	}
	s.finish(ctx, scanID)
}

func (s *Scanner) processTrack(ctx context.Context, scanID, now int64, a audioEntry, dm *dirMeta, folderID int64, folderCover int64, idx, total int) error {
	abs := a.abs
	st, err := os.Stat(abs)
	if err != nil {
		return err
	}
	mtime, size := st.ModTime().UnixNano(), st.Size()
	probe, err := ProbeFile(ctx, s.cfg.FFprobePath, abs, a.ext)
	if err != nil {
		return err
	}
	if probe.Codec == "" {
		return errors.New("没有音频流")
	}

	baseName := strings.TrimSuffix(path.Base(a.rel), path.Ext(a.rel))
	title := cleanText(probe.Title, 500)
	if title == "" {
		title = cleanText(baseName, 500)
	}
	artist := cleanText(probe.Artist, 300)
	if artist == "" {
		artist = "未知歌手"
	}
	album := cleanText(probe.Album, 500)
	if album == "" {
		if a.dir != "" {
			album = cleanText(path.Base(a.dir), 500)
		} else {
			album = "未知专辑"
		}
	}
	genre := cleanText(probe.Genre, 120)
	if genre == "" {
		genre = "未分类"
	}
	albumArtist := cleanText(probe.AlbumArtist, 300)
	if albumArtist == "" {
		if probe.Compilation {
			albumArtist = "群星"
		} else {
			albumArtist = artist
		}
	}

	// Cover: folder image wins; otherwise embedded art is cached on the SSD.
	var coverID *int64
	if folderCover > 0 {
		v := folderCover
		coverID = &v
	} else if probe.HasPicture {
		key := fmt.Sprintf("embedded:%s:%d:%d", a.rel, mtime, size)
		var id int64
		var cerr error
		if probe.Picture != nil {
			id, cerr = s.covers.FromPicture(ctx, probe.Picture, key)
		}
		if probe.Picture == nil || cerr != nil {
			id, cerr = s.covers.FromAudioEmbedded(ctx, abs, key)
		}
		if cerr != nil {
			slog.Warn("embedded cover failed", "path", a.rel, "error", cerr)
		} else {
			coverID = &id
		}
	}

	// Lyrics priority: sidecar .lrc > embedded > sidecar .txt.
	lyrics, lyricsSource, synced := "", "", false
	stem := strings.ToLower(baseName)
	if dm != nil {
		if p, ok := dm.lrc[stem]; ok {
			if text, err := ReadTextFile(p, 256<<10); err == nil && text != "" {
				lyrics, lyricsSource, synced = text, "lrc", LooksSyncedLyrics(text)
			}
		}
	}
	if lyrics == "" && strings.TrimSpace(probe.Lyrics) != "" {
		text := strings.TrimSpace(strings.ReplaceAll(strings.ReplaceAll(probe.Lyrics, "\r\n", "\n"), "\r", "\n"))
		if text != "" {
			lyrics, lyricsSource, synced = text, "embedded", LooksSyncedLyrics(text)
		}
	}
	if lyrics == "" && dm != nil {
		if p, ok := dm.txt[stem]; ok {
			if text, err := ReadTextFile(p, 256<<10); err == nil && text != "" {
				lyrics, lyricsSource, synced = text, "txt", false
			}
		}
	}

	tx, err := s.db.BeginScanTx(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback()

	artistID, err := s.db.UpsertArtist(ctx, tx, artist, scanID)
	if err != nil {
		return err
	}
	albumArtistID, err := s.db.UpsertArtist(ctx, tx, albumArtist, scanID)
	if err != nil {
		return err
	}
	albumKey := strings.ToLower(album) + "\x00" + strings.ToLower(albumArtist)
	albumID, err := s.db.UpsertAlbum(ctx, tx, albumKey, album, albumArtist, &albumArtistID, probe.Year, coverID, scanID, now)
	if err != nil {
		return err
	}
	genreID, genreName, err := s.db.UpsertGenre(ctx, tx, genre, scanID)
	if err != nil {
		return err
	}
	_, existed, err := s.db.TrackIDByPath(ctx, tx, a.rel)
	if err != nil {
		return err
	}
	rec := store.TrackRecord{
		Path:           a.rel,
		Title:          title,
		Artist:         artist,
		ArtistID:       &artistID,
		Album:          album,
		AlbumID:        &albumID,
		AlbumArtist:    albumArtist,
		Genre:          genreName,
		GenreID:        &genreID,
		FolderID:       &folderID,
		Year:           probe.Year,
		TrackNo:        probe.TrackNo,
		DiscNo:         probe.DiscNo,
		DurationMS:     probe.DurationMS,
		Format:         strings.ToUpper(a.ext),
		Codec:          probe.Codec,
		Container:      probe.Container,
		Bitrate:        probe.Bitrate,
		SampleRate:     probe.SampleRate,
		Channels:       probe.Channels,
		BitDepth:       probe.BitDepth,
		FileSize:       size,
		FileMtime:      mtime,
		CoverID:        coverID,
		Lyrics:         lyrics,
		LyricsSource:   lyricsSource,
		LyricsSynced:   synced,
		NeedsTranscode: NeedsTranscode(a.ext, probe.Codec),
		ScanID:         scanID,
		AddedAt:        now,
		UpdatedAt:      now,
	}
	if err := s.db.UpsertTrack(ctx, tx, rec); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.update(func(st *model.ScanStatus) {
		st.Processed++
		if existed {
			st.Updated++
		} else {
			st.Added++
		}
	})
	if idx%100 == 0 || idx == total {
		slog.Info("scan progress", "processed", idx, "total", total)
	}
	return nil
}

func (s *Scanner) finish(ctx context.Context, scanID int64) {
	s.update(func(st *model.ScanStatus) { st.Phase = "finalizing" })
	tx, err := s.db.BeginScanTx(ctx)
	if err != nil {
		s.fail(err)
		return
	}
	removed, orphanCovers, err := s.db.FinalizeScan(ctx, tx, scanID)
	if err != nil {
		tx.Rollback()
		s.fail(err)
		return
	}
	if err := tx.Commit(); err != nil {
		s.fail(err)
		return
	}
	for _, name := range orphanCovers {
		_ = os.Remove(s.covers.Path(name))
	}
	now := time.Now().Unix()
	if err := s.db.SetMeta(ctx, "last_scan_at", fmt.Sprintf("%d", now)); err != nil {
		s.fail(err)
		return
	}
	_ = MarkScanFinishedNS(ctx, s.db)
	s.update(func(st *model.ScanStatus) {
		st.Running = false
		st.Phase = "done"
		st.Removed = int(removed)
		st.LastScanAt = now
		st.FinishedAt = now
		st.LastError = ""
	})
	s.persistSummary()
	slog.Info("scan finished", "tracks", s.Status().Total, "added", s.Status().Added, "updated", s.Status().Updated, "removed", removed, "failed", s.Status().Failed)
	// Hand the scan's working memory back to the OS right away so the container
	// stays small while the library sits idle.
	debug.FreeOSMemory()
}

func (s *Scanner) walk(roots *Roots) ([]audioEntry, map[string]*dirMeta, error) {
	dirs := map[string]*dirMeta{}
	dir := func(rel string) *dirMeta {
		dm := dirs[rel]
		if dm == nil {
			dm = &dirMeta{lrc: map[string]string{}, txt: map[string]string{}}
			dirs[rel] = dm
		}
		return dm
	}
	dir("")
	audio := make([]audioEntry, 0, 256)
	multi := roots.Multi()
	for _, root := range roots.List() {
		absRoot := filepath.Clean(root.Path)
		st, err := os.Stat(absRoot)
		if err != nil {
			return nil, nil, fmt.Errorf("无法访问音乐目录 %s: %w", absRoot, err)
		}
		if !st.IsDir() {
			return nil, nil, fmt.Errorf("音乐路径不是目录: %s", absRoot)
		}
		if multi {
			// Every configured root is visible as its own top-level folder.
			dir(root.Prefix)
		}
		walkErr := filepath.WalkDir(absRoot, func(p string, d fs.DirEntry, werr error) error {
			if werr != nil {
				if p == absRoot {
					return werr
				}
				if d != nil && d.IsDir() {
					slog.Warn("skip unreadable dir", "path", p, "error", werr)
					return fs.SkipDir
				}
				return nil
			}
			if p == absRoot {
				return nil
			}
			name := d.Name()
			if d.IsDir() {
				if d.Type()&os.ModeSymlink != 0 || skipDir(name) {
					return fs.SkipDir
				}
				return nil
			}
			if d.Type()&os.ModeSymlink != 0 || !d.Type().IsRegular() {
				return nil
			}
			rel, err := filepath.Rel(absRoot, p)
			if err != nil {
				return nil
			}
			rel = filepath.ToSlash(rel)
			dirRel := path.Dir(rel)
			if dirRel == "." {
				dirRel = ""
			}
			virtDir := dirRel
			if multi {
				virtDir = root.Prefix
				if dirRel != "" {
					virtDir = root.Prefix + "/" + dirRel
				}
			}
			ext := strings.ToLower(filepath.Ext(name))
			switch {
			case IsAudioExt(ext):
				virt := rel
				if multi {
					virt = root.Prefix + "/" + rel
				}
				audio = append(audio, audioEntry{abs: p, rel: virt, dir: virtDir, ext: strings.TrimPrefix(ext, ".")})
			case IsImageExt(ext):
				dm := dir(virtDir)
				dm.images = append(dm.images, p)
			case ext == ".lrc" || ext == ".txt":
				dm := dir(virtDir)
				key := strings.ToLower(strings.TrimSuffix(name, ext))
				if ext == ".lrc" {
					dm.lrc[key] = p
				} else {
					dm.txt[key] = p
				}
			}
			return nil
		})
		if walkErr != nil {
			return nil, nil, fmt.Errorf("遍历音乐目录 %s 失败: %w", absRoot, walkErr)
		}
	}
	sort.Slice(audio, func(i, j int) bool { return audio[i].rel < audio[j].rel })
	for _, dm := range dirs {
		sort.Strings(dm.images)
	}
	return audio, dirs, nil
}

func skipDir(name string) bool {
	if strings.HasPrefix(name, ".") || strings.HasPrefix(name, "$") || strings.HasPrefix(name, "#") {
		return true
	}
	switch strings.ToLower(name) {
	case "@eadir", "@recycle", "@recently-snapshot", "system volume information", "lost+found", "node_modules", "__macosx", "timemachine":
		return true
	}
	return false
}

func chooseFolderImage(images []string) string {
	if len(images) == 0 {
		return ""
	}
	rank := func(p string) int {
		base := strings.ToLower(filepath.Base(p))
		stem := strings.TrimSuffix(base, filepath.Ext(base))
		switch stem {
		case "cover":
			return 0
		case "folder":
			return 1
		case "front":
			return 2
		case "album":
			return 3
		case "artwork":
			return 4
		case "thumb":
			return 5
		}
		switch stem {
		case "back", "inside", "disc", "cd", "spine", "booklet":
			return 90
		}
		return 50
	}
	best := images[0]
	bestRank := rank(best)
	for _, img := range images[1:] {
		r := rank(img)
		if r < bestRank || (r == bestRank && strings.ToLower(img) < strings.ToLower(best)) {
			best, bestRank = img, r
		}
	}
	return best
}

func ensureFolder(ctx context.Context, tx *sql.Tx, db *store.Store, rel string, scanID, now int64, cache map[string]int64) (int64, error) {
	if id, ok := cache[rel]; ok {
		return id, nil
	}
	if rel == "" {
		id, err := db.UpsertFolder(ctx, tx, "", "", "音乐库", scanID, now)
		if err == nil {
			cache[""] = id
		}
		return id, err
	}
	parent := parentDir(rel)
	if _, err := ensureFolder(ctx, tx, db, parent, scanID, now, cache); err != nil {
		return 0, err
	}
	id, err := db.UpsertFolder(ctx, tx, rel, parent, path.Base(rel), scanID, now)
	if err == nil {
		cache[rel] = id
	}
	return id, err
}

func parentDir(rel string) string {
	if rel == "" {
		return ""
	}
	p := path.Dir(rel)
	if p == "." || p == "/" {
		return ""
	}
	return p
}

func pathDepth(rel string) int {
	if rel == "" {
		return 0
	}
	return strings.Count(rel, "/") + 1
}

func cleanText(s string, max int) string {
	s = strings.TrimSpace(strings.ReplaceAll(strings.ReplaceAll(s, "\x00", ""), "\r", " "))
	if utf8.RuneCountInString(s) > max {
		r := []rune(s)
		s = string(r[:max])
	}
	return s
}
