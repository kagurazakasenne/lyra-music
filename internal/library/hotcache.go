package library

import (
	"context"
	"fmt"
	"io"
	"log/slog"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"lyra/internal/model"
)

const (
	metaHotEnabled = "hot_cache_enabled"
	metaHotLimitMB = "hot_cache_mb"
	minHotLimitMB  = 64
	maxHotLimitMB  = 64 * 1024
)

// hotJob is a unit of work for the single background worker that fills the
// SSD hot cache. Serialising copies keeps HDD head movement (and power) low.
type hotJob struct {
	file model.TrackFile
	src  string
}

func (s *Streamer) hotWorker() {
	for job := range s.hotQueue {
		ok := s.processHot(job)
		s.hotMu.Lock()
		delete(s.hotPending, job.file.ID)
		s.hotMu.Unlock()

		s.pfMu.Lock()
		if s.pfPending[job.file.ID] {
			delete(s.pfPending, job.file.ID)
			if ok {
				s.pfDone++
			} else {
				s.pfFailed++
			}
		}
		s.pfMu.Unlock()
	}
}

// processHot ensures a track is available on the SSD: native files are copied
// into the hot cache directory, other formats are transcoded into the
// transcode cache. It reports whether the track is now SSD-resident.
func (s *Streamer) processHot(job hotJob) bool {
	ctx := context.Background()
	enabled, limit := s.hotConfig(ctx)
	if !enabled {
		return false
	}
	if job.file.NeedsTranscode {
		_, err := s.ensureTranscodedCtx(ctx, job.file)
		if err != nil {
			slog.Warn("prefetch transcode failed", "track", job.file.ID, "error", err)
			return false
		}
		return true
	}
	hp := s.hotPath(job.file)
	if st, err := os.Stat(hp); err == nil && st.Size() > 0 && (job.file.FileSize <= 0 || st.Size() == job.file.FileSize) {
		return true
	}
	src := job.src
	if src == "" {
		var err error
		src, err = s.resolveSource(ctx, job.file)
		if err != nil {
			return false
		}
	}
	if err := copyFileAtomic(src, hp); err != nil {
		slog.Warn("hot cache copy failed", "track", job.file.ID, "error", err)
		return false
	}
	now := time.Now()
	_ = os.Chtimes(hp, now, now)
	s.evictHot(limit, filepath.Base(hp))
	return true
}

func (s *Streamer) enqueueHot(job hotJob) bool {
	s.hotMu.Lock()
	if s.hotPending[job.file.ID] {
		s.hotMu.Unlock()
		return true
	}
	s.hotPending[job.file.ID] = true
	s.hotMu.Unlock()
	select {
	case s.hotQueue <- job:
		return true
	default:
		// Queue is full: drop the opportunistic copy, playback is unaffected.
		s.hotMu.Lock()
		delete(s.hotPending, job.file.ID)
		s.hotMu.Unlock()
		return false
	}
}

// hotConfig returns the effective hot cache switch and limit in bytes.
func (s *Streamer) hotConfig(ctx context.Context) (bool, int64) {
	enabled := s.hotDefaultMB > 0
	if raw, err := s.db.GetMeta(ctx, metaHotEnabled); err == nil {
		enabled = raw == "1" || raw == "true"
	}
	mb := s.hotDefaultMB
	if raw, err := s.db.GetMeta(ctx, metaHotLimitMB); err == nil {
		if v, e := strconv.ParseInt(strings.TrimSpace(raw), 10, 64); e == nil && v > 0 {
			mb = v
		}
	}
	if mb <= 0 {
		return false, 0
	}
	return enabled, mb * 1024 * 1024
}

// HotEnabled reports whether the SSD hot cache is currently active.
func (s *Streamer) HotEnabled(ctx context.Context) bool {
	enabled, _ := s.hotConfig(ctx)
	return enabled
}

func (s *Streamer) hotPath(f model.TrackFile) string {
	return filepath.Join(s.hotDir, fmt.Sprintf("%d-%d-%d.%s", f.ID, f.FileMtime, f.FileSize, hotExt(f.Format)))
}

func hotExt(format string) string {
	var b strings.Builder
	for _, r := range strings.ToLower(format) {
		if (r >= 'a' && r <= 'z') || (r >= '0' && r <= '9') {
			b.WriteRune(r)
		}
	}
	if b.Len() == 0 || b.Len() > 8 {
		return "bin"
	}
	return b.String()
}

func copyFileAtomic(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := dst + ".part"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o640)
	if err != nil {
		return err
	}
	buf := make([]byte, 256*1024)
	if _, err := io.CopyBuffer(out, in, buf); err != nil {
		out.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, dst); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

// Prefetch queues tracks so they become SSD-resident. It returns how many
// tracks were accepted into the queue.
func (s *Streamer) Prefetch(ctx context.Context, files []model.TrackFile) int {
	enabled, _ := s.hotConfig(ctx)
	if !enabled || len(files) == 0 {
		return 0
	}
	roots := LoadRoots(ctx, s.db, s.defaultMusicDir)
	queued := 0
	for _, f := range files {
		var src string
		if !f.NeedsTranscode {
			abs, _, ok := roots.Resolve(f.RelPath)
			if !ok {
				continue
			}
			src = abs
		}
		s.pfMu.Lock()
		if s.pfDone+s.pfFailed >= s.pfTotal {
			s.pfTotal, s.pfDone, s.pfFailed = 0, 0, 0
		}
		s.pfPending[f.ID] = true
		s.pfTotal++
		s.pfMu.Unlock()
		job := hotJob{file: f, src: src}
		sent := s.enqueueHot(job)
		if !sent {
			// Queue full: wait briefly for the worker instead of dropping the job.
			timer := time.NewTimer(5 * time.Second)
			select {
			case s.hotQueue <- job:
				timer.Stop()
			case <-timer.C:
				s.pfMu.Lock()
				delete(s.pfPending, f.ID)
				s.pfTotal--
				s.pfMu.Unlock()
				continue
			case <-ctx.Done():
				timer.Stop()
				s.pfMu.Lock()
				delete(s.pfPending, f.ID)
				s.pfTotal--
				s.pfMu.Unlock()
				continue
			}
		}
		queued++
	}
	return queued
}

// SetHotSettings persists the hot cache configuration and applies it at once.
func (s *Streamer) SetHotSettings(ctx context.Context, enabled bool, limitMB int64) error {
	if enabled {
		if limitMB < minHotLimitMB {
			return fmt.Errorf("热缓存容量不能小于 %d MB", minHotLimitMB)
		}
		if limitMB > maxHotLimitMB {
			return fmt.Errorf("热缓存容量不能超过 %d MB", maxHotLimitMB)
		}
	} else if limitMB <= 0 {
		limitMB = s.hotDefaultMB
	}
	flag := "0"
	if enabled {
		flag = "1"
	}
	if err := s.db.SetMeta(ctx, metaHotEnabled, flag); err != nil {
		return err
	}
	if limitMB > 0 {
		if err := s.db.SetMeta(ctx, metaHotLimitMB, strconv.FormatInt(limitMB, 10)); err != nil {
			return err
		}
	}
	if !enabled {
		s.clearHot()
	} else {
		s.evictHot(limitMB*1024*1024, "")
	}
	return nil
}

// CacheStatus reports SSD cache usage and prefetch progress.
func (s *Streamer) CacheStatus(ctx context.Context) model.CacheStatus {
	enabled, limit := s.hotConfig(ctx)
	used, files := dirUsage(s.hotDir, false)
	tUsed, tFiles := dirUsage(s.cacheDir, true)
	s.pfMu.Lock()
	pf := model.PrefetchStatus{Running: s.pfDone+s.pfFailed < s.pfTotal, Total: s.pfTotal, Done: s.pfDone, Failed: s.pfFailed}
	s.pfMu.Unlock()
	if q := pf.Total - pf.Done - pf.Failed; q > 0 {
		pf.Queued = q
	}
	return model.CacheStatus{
		Enabled: enabled, LimitBytes: limit, UsedBytes: used, Files: files,
		TranscodeUsedBytes: tUsed, TranscodeFiles: tFiles, Prefetch: pf,
	}
}

func dirUsage(dir string, transcodeOnly bool) (int64, int) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0, 0
	}
	var total int64
	n := 0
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
		total += info.Size()
		n++
	}
	return total, n
}

func (s *Streamer) evictHot(limit int64, keep string) {
	if limit <= 0 {
		return
	}
	s.hotMu.Lock()
	defer s.hotMu.Unlock()
	s.evictDir(s.hotDir, limit, keep, false)
}

func (s *Streamer) clearHot() {
	s.hotMu.Lock()
	defer s.hotMu.Unlock()
	entries, err := os.ReadDir(s.hotDir)
	if err != nil {
		return
	}
	for _, e := range entries {
		if !e.IsDir() {
			_ = os.Remove(filepath.Join(s.hotDir, e.Name()))
		}
	}
}
