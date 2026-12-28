package library

import (
	"context"
	"os"
	"path/filepath"
	"testing"

	"lyra/internal/store"
)

func TestNormalizeRootSettings(t *testing.T) {
	bad := []struct {
		name string
		in   []RootSetting
	}{
		{"empty", nil},
		{"relative", []RootSetting{{Path: "music"}}},
		{"root fs", []RootSetting{{Path: "/"}}},
		{"reserved proc", []RootSetting{{Path: "/proc"}}},
		{"reserved nested", []RootSetting{{Path: "/etc/lyra"}}},
		{"data dir", []RootSetting{{Path: "/data/music"}}},
		{"nul byte", []RootSetting{{Path: "/music\x00"}}},
		{"nested roots", []RootSetting{{Path: "/music"}, {Path: "/music/live"}}},
		{"too many", []RootSetting{
			{Path: "/m1"}, {Path: "/m2"}, {Path: "/m3"}, {Path: "/m4"}, {Path: "/m5"},
			{Path: "/m6"}, {Path: "/m7"}, {Path: "/m8"}, {Path: "/m9"},
		}},
	}
	for _, tc := range bad {
		if _, err := NormalizeRootSettings(tc.in, "/data"); err == nil {
			t.Errorf("%s: expected error", tc.name)
		}
	}

	got, err := NormalizeRootSettings([]RootSetting{
		{Path: " /music/ "}, {Path: "/music"}, {Path: "/music2", Name: " 无损 / 收藏 "},
	}, "/data")
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(got) != 2 {
		t.Fatalf("expected dedupe to 2 roots, got %d: %+v", len(got), got)
	}
	if got[0].Path != "/music" || got[1].Path != "/music2" {
		t.Errorf("paths not cleaned: %+v", got)
	}
	if got[1].Name != "无损 - 收藏" {
		t.Errorf("name not sanitized: %q", got[1].Name)
	}
}

func TestSingleRootNamespace(t *testing.T) {
	r := BuildRoots([]RootSetting{{Path: "/music"}})
	if r.Multi() {
		t.Fatal("single root must not be multi")
	}
	abs, root, ok := r.Resolve("周杰伦/范特西/01.mp3")
	if !ok || abs != filepath.FromSlash("/music/周杰伦/范特西/01.mp3") || root.Prefix != "" {
		t.Fatalf("resolve failed: abs=%q root=%+v ok=%v", abs, root, ok)
	}
	if _, _, ok := r.Resolve("../../etc/passwd"); ok {
		t.Fatal("path traversal must not resolve")
	}
	if _, _, ok := r.Resolve(""); ok {
		t.Fatal("empty path must not resolve")
	}
	if v, ok := r.Virtualize("/music/a/b.flac"); !ok || v != "a/b.flac" {
		t.Fatalf("virtualize: %q %v", v, ok)
	}
	if dp := r.DisplayPath("a/b.flac", "/music", "/vol1/音乐"); dp != "/vol1/音乐/a/b.flac" {
		t.Fatalf("display path: %q", dp)
	}
}

func TestMultiRootNamespace(t *testing.T) {
	r := BuildRoots([]RootSetting{
		{Path: "/music"}, {Path: "/music2", Name: "音乐"}, {Path: "/mnt/music"},
	})
	if !r.Multi() || r.Len() != 3 {
		t.Fatalf("expected 3 roots, got %+v", r.List())
	}
	names := map[string]bool{}
	for _, root := range r.List() {
		if names[root.Prefix] {
			t.Fatalf("duplicate prefix %q", root.Prefix)
		}
		names[root.Prefix] = true
	}
	// basename "music" for /music and /mnt/music must be disambiguated
	if r.List()[0].Prefix != "music" || r.List()[2].Prefix != "music 2" {
		t.Fatalf("unexpected prefixes: %q %q", r.List()[0].Prefix, r.List()[2].Prefix)
	}
	abs, root, ok := r.Resolve("音乐/专辑/01.flac")
	if !ok || abs != filepath.FromSlash("/music2/专辑/01.flac") || root.Path != "/music2" {
		t.Fatalf("multi resolve failed: %q %+v %v", abs, root, ok)
	}
	if _, _, ok := r.Resolve("不存在/01.flac"); ok {
		t.Fatal("unknown prefix must not resolve")
	}
	if _, _, ok := r.Resolve("音乐/../secret"); ok {
		t.Fatal("traversal inside a prefix must not resolve")
	}
	if v, ok := r.Virtualize("/mnt/music/x/y.mp3"); !ok || v != "music 2/x/y.mp3" {
		t.Fatalf("virtualize multi: %q %v", v, ok)
	}
	if dp := r.DisplayPath("音乐/专辑/01.flac", "/music", "/music"); dp != "/music2/专辑/01.flac" {
		t.Fatalf("display path multi: %q", dp)
	}
	if dp := r.DisplayPath("music/a.mp3", "/music", "/vol1/音乐"); dp != "/vol1/音乐/a.mp3" {
		t.Fatalf("display path primary: %q", dp)
	}
}

func TestRootSettingsRoundTrip(t *testing.T) {
	db, err := store.Open(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	ctx := context.Background()

	// Default when nothing is stored.
	got := LoadRoots(ctx, db, "/music")
	if got.Multi() || got.Paths()[0] != "/music" {
		t.Fatalf("unexpected default roots: %+v", got.List())
	}

	if _, err := SaveRootSettings(ctx, db, []RootSetting{{Path: "/music"}, {Path: "/music2", Name: "无损"}}, "/music", "/data"); err != nil {
		t.Fatal(err)
	}
	got = LoadRoots(ctx, db, "/music")
	if !got.Multi() || got.Len() != 2 || got.List()[1].Prefix != "无损" {
		t.Fatalf("unexpected saved roots: %+v", got.List())
	}

	// Legacy plain string list is still accepted.
	if err := db.SetMeta(ctx, metaMusicRoots, `["/legacy"]`); err != nil {
		t.Fatal(err)
	}
	got = LoadRoots(ctx, db, "/music")
	if got.Multi() || got.Paths()[0] != "/legacy" {
		t.Fatalf("legacy roots not loaded: %+v", got.List())
	}

	// NeedsRescan only after a change that follows the last scan.
	if NeedsRescan(ctx, db) {
		t.Fatal("fresh database must not need a rescan")
	}
	if err := MarkScanFinishedNS(ctx, db); err != nil {
		t.Fatal(err)
	}
	if NeedsRescan(ctx, db) {
		t.Fatal("unchanged roots must not need a rescan")
	}
	if err := MarkRootsUpdated(ctx, db); err != nil {
		t.Fatal(err)
	}
	if !NeedsRescan(ctx, db) {
		t.Fatal("roots changed after scan must need a rescan")
	}
	if err := MarkScanFinishedNS(ctx, db); err != nil {
		t.Fatal(err)
	}
	if NeedsRescan(ctx, db) {
		t.Fatal("rescan must clear the flag")
	}
}

func TestDetectRootCandidates(t *testing.T) {
	// Use a directory outside /tmp: /tmp is a reserved system path and is
	// intentionally never offered as a music root.
	dir, err := os.MkdirTemp(".", "lyra-roots-")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = os.RemoveAll(dir) })
	abs, err := filepath.Abs(dir)
	if err != nil {
		t.Fatal(err)
	}
	roots := BuildRoots([]RootSetting{{Path: abs}})
	dataDir := filepath.Join(abs, "data")
	cands := DetectRootCandidates(abs, dataDir, roots)
	found := false
	for _, c := range cands {
		if isReservedPath(c.Path) {
			t.Fatalf("reserved path offered as candidate: %s", c.Path)
		}
		if c.Path == dataDir {
			t.Fatalf("data dir offered as candidate: %s", c.Path)
		}
		if c.Path == abs {
			found = true
			if !c.Exists || !c.IsDir || !c.InUse {
				t.Fatalf("default dir candidate flags wrong: %+v", c)
			}
		}
	}
	if !found {
		t.Fatalf("default dir missing from candidates: %+v", cands)
	}
}
