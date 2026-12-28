package library

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"lyra/internal/model"
	"lyra/internal/store"
)

type transcodeJob struct {
	done chan struct{}
	err  error
	path string
}

// Streamer serves audio with HTTP Range support. Native formats are read from
// the configured music roots on first play and then served from the SSD hot
// cache; formats the browser/ExoPlayer cannot decode are transcoded once into
// the SSD transcode cache. Besides the scanner this is the only code that
// reads the music directories.
type Streamer struct {
	db              *store.Store
	defaultMusicDir string
	cacheDir        string
	hotDir          string
	ffmpeg          string
	cacheLimit      int64
	hotDefaultMB    int64

	mu   sync.Mutex
	jobs map[string]*transcodeJob

	hotMu      sync.Mutex
	hotPending map[int64]bool
	hotQueue   chan hotJob

	pfMu       sync.Mutex
	pfPending  map[int64]bool
	pfTotal    int
	pfDone     int
	pfFailed   int
}

func NewStreamer(db *store.Store, defaultMusicDir, cacheDir, hotDir, ffmpeg string, cacheLimitMB, hotDefaultMB int64) (*Streamer, error) {
	for _, dir := range []string{cacheDir, hotDir} {
		if err := os.MkdirAll(dir, 0o750); err != nil {
			return nil, err
		}
		// Remove partial files from a previous crash. Only SSD directories are touched.
		if entries, err := os.ReadDir(dir); err == nil {
			for _, e := range entries {
				if strings.Contains(e.Name(), ".part") {
					_ = os.Remove(filepath.Join(dir, e.Name()))
				}
			}
		}
	}
	s := &Streamer{
		db: db, defaultMusicDir: filepath.Clean(defaultMusicDir), cacheDir: cacheDir, hotDir: hotDir, ffmpeg: ffmpeg,
		cacheLimit: cacheLimitMB * 1024 * 1024, hotDefaultMB: hotDefaultMB,
		jobs: map[string]*transcodeJob{}, hotPending: map[int64]bool{}, pfPending: map[int64]bool{},
		hotQueue: make(chan hotJob, 2048),
	}
	go s.hotWorker()
	return s, nil
}

// Serve writes the audio stream. Hot-cache hits are served without opening any
// file on the music disk at all.
func (s *Streamer) Serve(w http.ResponseWriter, r *http.Request, f model.TrackFile) {
	ctx := r.Context()
	roots := LoadRoots(ctx, s.db, s.defaultMusicDir)
	src, _, ok := roots.Resolve(f.RelPath)
	if !ok {
		http.Error(w, `{"error":"音频文件不可用"}`, http.StatusNotFound)
		return
	}
	if f.NeedsTranscode {
		ext := "mp3"
		if IsLosslessCodec(f.Codec) {
			ext = "flac"
		}
		target, err := s.ensureTranscodedCtx(ctx, f)
		if err != nil {
			if ctx.Err() == nil {
				slog.Warn("transcode failed", "track", f.ID, "error", err)
				http.Error(w, `{"error":"无法转码此音频格式"}`, http.StatusUnprocessableEntity)
			}
			return
		}
		s.serveFile(w, r, target, f, mimeForFormat(ext, ext))
		return
	}
	mime := mimeForFormat(f.Format, f.Codec)
	if enabled, _ := s.hotConfig(ctx); enabled {
		hp := s.hotPath(f)
		if st, err := os.Stat(hp); err == nil && st.Size() > 0 {
			now := time.Now()
			_ = os.Chtimes(hp, now, now) // LRU touch on the SSD
			s.serveFile(w, r, hp, f, mime)
			return
		}
		// First play: stream from the music disk and copy to the SSD in the
		// background so the next play never wakes the HDD again.
		s.enqueueHot(hotJob{file: f, src: src})
	}
	s.serveFile(w, r, src, f, mime)
}

func (s *Streamer) transcodeTarget(f model.TrackFile) (target, ext, key string, lossless bool) {
	lossless = IsLosslessCodec(f.Codec)
	ext = "mp3"
	if lossless {
		ext = "flac"
	}
	key = fmt.Sprintf("%d-%d-%d-%s", f.ID, f.FileMtime, f.FileSize, ext)
	return filepath.Join(s.cacheDir, key+"."+ext), ext, key, lossless
}

func (s *Streamer) ensureTranscodedCtx(ctx context.Context, f model.TrackFile) (string, error) {
	target, ext, key, lossless := s.transcodeTarget(f)
	if st, err := os.Stat(target); err == nil && st.Size() > 0 {
		return target, nil
	}
	job := s.ensureJob(f, key, target, ext, lossless)
	select {
	case <-job.done:
		if job.err != nil {
			return "", job.err
		}
		return target, nil
	case <-ctx.Done():
		return "", ctx.Err()
	}
}

func (s *Streamer) ensureJob(f model.TrackFile, key, target, ext string, lossless bool) *transcodeJob {
	s.mu.Lock()
	if j, ok := s.jobs[key]; ok {
		s.mu.Unlock()
		return j
	}
	j := &transcodeJob{done: make(chan struct{})}
	s.jobs[key] = j
	s.mu.Unlock()

	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 45*time.Minute)
		defer cancel()
		err := s.runTranscode(ctx, f, target, ext, lossless)
		s.mu.Lock()
		j.err = err
		j.path = target
		delete(s.jobs, key)
		s.mu.Unlock()
		close(j.done)
		if err == nil {
			s.evictTranscodeCache(key + "." + ext)
		}
	}()
	return j
}

func (s *Streamer) resolveSource(ctx context.Context, f model.TrackFile) (string, error) {
	roots := LoadRoots(ctx, s.db, s.defaultMusicDir)
	abs, _, ok := roots.Resolve(f.RelPath)
	if !ok {
		return "", errors.New("track path is outside the configured music roots")
	}
	return abs, nil
}

func (s *Streamer) runTranscode(ctx context.Context, f model.TrackFile, target, ext string, lossless bool) error {
	src, err := s.resolveSource(ctx, f)
	if err != nil {
		return err
	}
	if _, err := os.Stat(src); err != nil {
		return fmt.Errorf("source: %w", err)
	}
	tmp := target + ".part"
	_ = os.Remove(tmp)
	args := []string{"-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-i", src,
		"-map", "0:a:0", "-vn", "-sn", "-dn", "-map_metadata", "-1", "-ac", "2"}
	if lossless {
		if IsDSDCodec(f.Codec) {
			args = append(args, "-ar", "88200")
		}
		args = append(args, "-c:a", "flac", "-compression_level", "5")
	} else {
		args = append(args, "-c:a", "libmp3lame", "-b:a", "192k", "-id3v2_version", "3")
	}
	args = append(args, "-threads", "2", "-f", map[string]string{"flac": "flac", "mp3": "mp3"}[ext], tmp)
	cmd := exec.CommandContext(ctx, s.ffmpeg, args...)
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		_ = os.Remove(tmp)
		msg := strings.TrimSpace(stderr.String())
		if msg == "" {
			msg = err.Error()
		}
		return fmt.Errorf("ffmpeg: %s", msg)
	}
	st, err := os.Stat(tmp)
	if err != nil || st.Size() == 0 {
		_ = os.Remove(tmp)
		return errors.New("ffmpeg produced an empty file")
	}
	if err := os.Rename(tmp, target); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

func (s *Streamer) serveFile(w http.ResponseWriter, r *http.Request, path string, f model.TrackFile, contentType string) {
	fh, err := os.Open(path)
	if err != nil {
		http.Error(w, `{"error":"音频文件不可用"}`, http.StatusNotFound)
		return
	}
	defer fh.Close()
	st, err := fh.Stat()
	if err != nil || st.IsDir() {
		http.Error(w, `{"error":"音频文件不可用"}`, http.StatusNotFound)
		return
	}
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Cache-Control", "private, no-store")
	w.Header().Set("Accept-Ranges", "bytes")
	http.ServeContent(w, r, st.Name(), st.ModTime(), fh)
}

// evictTranscodeCache keeps the transcoded-files directory under its limit.
func (s *Streamer) evictTranscodeCache(keep string) {
	if s.cacheLimit <= 0 {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.evictDir(s.cacheDir, s.cacheLimit, keep, true)
}

// evictDir removes the least recently used files from dir until usage drops to
// 80% of limit. Only .flac/.mp3 are considered when transcodeOnly is set.
func (s *Streamer) evictDir(dir string, limit int64, keep string, transcodeOnly bool) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	type item struct {
		name string
		size int64
		mod  time.Time
	}
	items := make([]item, 0, len(entries))
	var total int64
	for _, e := range entries {
		if e.IsDir() || strings.Contains(e.Name(), ".part") {
			continue
		}
		if transcodeOnly {
			ext := strings.ToLower(filepath.Ext(e.Name()))
			if ext != ".flac" && ext != ".mp3" {
				continue
			}
		}
		info, err := e.Info()
		if err != nil {
			continue
		}
		items = append(items, item{name: e.Name(), size: info.Size(), mod: info.ModTime()})
		total += info.Size()
	}
	if total <= limit {
		return
	}
	sort.Slice(items, func(i, j int) bool { return items[i].mod.Before(items[j].mod) })
	target := limit * 8 / 10
	for _, it := range items {
		if total <= target {
			break
		}
		if it.name == keep {
			continue
		}
		if err := os.Remove(filepath.Join(dir, it.name)); err == nil {
			total -= it.size
		}
	}
}

func safeJoin(root, rel string) (string, error) {
	rel = strings.TrimPrefix(rel, "/")
	if rel == "" {
		return "", errors.New("empty path")
	}
	clean := filepath.Clean(filepath.FromSlash(rel))
	if clean == "." || clean == ".." || filepath.IsAbs(clean) || strings.HasPrefix(clean, ".."+string(filepath.Separator)) {
		return "", errors.New("path escapes music root")
	}
	full := filepath.Join(root, clean)
	r, err := filepath.Rel(root, full)
	if err != nil || r == ".." || strings.HasPrefix(r, ".."+string(filepath.Separator)) {
		return "", errors.New("path escapes music root")
	}
	return full, nil
}

func mimeForFormat(format, codec string) string {
	switch strings.ToLower(strings.TrimPrefix(format, ".")) {
	case "mp3":
		return "audio/mpeg"
	case "flac":
		return "audio/flac"
	case "m4a", "mp4", "m4b", "aac":
		return "audio/mp4"
	case "ogg", "oga", "opus":
		return "audio/ogg"
	case "wav", "wave":
		return "audio/wav"
	default:
		return "application/octet-stream"
	}
}
