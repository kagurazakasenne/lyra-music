package library

import (
	"bytes"
	"context"
	"os"
	"path/filepath"
	"testing"
	"time"

	"lyra/internal/model"
	"lyra/internal/store"
)

func TestHotCacheCopyPrefetchAndClear(t *testing.T) {
	tmp := t.TempDir()
	musicDir := filepath.Join(tmp, "music")
	if err := os.MkdirAll(musicDir, 0o750); err != nil {
		t.Fatal(err)
	}
	payload := bytes.Repeat([]byte("lyra-hot-cache-"), 4096)
	if err := os.WriteFile(filepath.Join(musicDir, "a.mp3"), payload, 0o640); err != nil {
		t.Fatal(err)
	}
	db, err := store.Open(filepath.Join(tmp, "data"))
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	ctx := context.Background()

	s, err := NewStreamer(db, musicDir, filepath.Join(tmp, "transcodes"), filepath.Join(tmp, "hotcache"), "ffmpeg", 64, 64)
	if err != nil {
		t.Fatal(err)
	}
	f := model.TrackFile{ID: 7, RelPath: "a.mp3", Format: "MP3", Codec: "mp3", FileSize: int64(len(payload)), FileMtime: 123}

	if queued := s.Prefetch(ctx, []model.TrackFile{f}); queued != 1 {
		t.Fatalf("expected 1 queued, got %d", queued)
	}
	deadline := time.Now().Add(3 * time.Second)
	var st model.CacheStatus
	for {
		st = s.CacheStatus(ctx)
		if st.Prefetch.Done+st.Prefetch.Failed >= st.Prefetch.Total && st.Prefetch.Total > 0 {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("prefetch did not finish: %+v", st.Prefetch)
		}
		time.Sleep(10 * time.Millisecond)
	}
	if st.Prefetch.Done != 1 || st.Prefetch.Failed != 0 {
		t.Fatalf("unexpected prefetch status: %+v", st.Prefetch)
	}
	if st.Files != 1 || st.UsedBytes != int64(len(payload)) || !st.Enabled {
		t.Fatalf("unexpected cache status: %+v", st)
	}
	cached, err := os.ReadFile(s.hotPath(f))
	if err != nil {
		t.Fatalf("hot file missing: %v", err)
	}
	if !bytes.Equal(cached, payload) {
		t.Fatal("hot cache content differs from source")
	}

	// Prefetching the same track again must not duplicate work or bytes.
	if queued := s.Prefetch(ctx, []model.TrackFile{f}); queued != 1 {
		t.Fatalf("expected 1 queued on re-prefetch, got %d", queued)
	}
	time.Sleep(100 * time.Millisecond)
	if st := s.CacheStatus(ctx); st.Files != 1 || st.UsedBytes != int64(len(payload)) {
		t.Fatalf("re-prefetch changed usage: %+v", st)
	}

	// Too small limits are rejected.
	if err := s.SetHotSettings(ctx, true, 32); err == nil {
		t.Fatal("expected limit below minimum to be rejected")
	}

	// Disabling clears the hot cache and stops accepting prefetch jobs.
	if err := s.SetHotSettings(ctx, false, 64); err != nil {
		t.Fatal(err)
	}
	st = s.CacheStatus(ctx)
	if st.Enabled || st.Files != 0 || st.UsedBytes != 0 {
		t.Fatalf("disable did not clear cache: %+v", st)
	}
	if queued := s.Prefetch(ctx, []model.TrackFile{f}); queued != 0 {
		t.Fatalf("disabled cache accepted %d jobs", queued)
	}
}

func TestHotCacheEviction(t *testing.T) {
	tmp := t.TempDir()
	hot := filepath.Join(tmp, "hot")
	if err := os.MkdirAll(hot, 0o750); err != nil {
		t.Fatal(err)
	}
	s := &Streamer{hotDir: hot}
	// Three 40-byte files, limit 100 bytes -> evict down to 80 bytes (oldest first).
	now := time.Now()
	for i, name := range []string{"a.mp3", "b.mp3", "c.mp3"} {
		p := filepath.Join(hot, name)
		if err := os.WriteFile(p, bytes.Repeat([]byte("x"), 40), 0o640); err != nil {
			t.Fatal(err)
		}
		ts := now.Add(time.Duration(i) * time.Minute)
		_ = os.Chtimes(p, ts, ts)
	}
	s.evictHot(100, "c.mp3")
	if _, err := os.Stat(filepath.Join(hot, "a.mp3")); !os.IsNotExist(err) {
		t.Fatal("oldest file should have been evicted")
	}
	for _, keep := range []string{"b.mp3", "c.mp3"} {
		if _, err := os.Stat(filepath.Join(hot, keep)); err != nil {
			t.Fatalf("%s should be kept: %v", keep, err)
		}
	}
}
