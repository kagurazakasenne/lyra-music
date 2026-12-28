package library

import "testing"

func TestNeedsTranscode(t *testing.T) {
	cases := []struct {
		ext, codec string
		want       bool
	}{
		{"mp3", "mp3", false},
		{"flac", "flac", false},
		{"m4a", "aac", false},
		{"m4a", "alac", true},
		{"ogg", "vorbis", false},
		{"opus", "opus", false},
		{"wav", "pcm_s16le", false},
		{"wav", "pcm_s24le", false},
		{"aiff", "pcm_s16be", true},
		{"ape", "ape", true},
		{"wv", "wavpack", true},
		{"wma", "wmav2", true},
		{"dsf", "dsd_lsbf", true},
		{"dff", "dsd_msbf_planar", true},
		{"mp3", "mp3float", true},
	}
	for _, c := range cases {
		if got := NeedsTranscode(c.ext, c.codec); got != c.want {
			t.Errorf("NeedsTranscode(%s,%s)=%v want %v", c.ext, c.codec, got, c.want)
		}
	}
}

func TestIsLosslessCodec(t *testing.T) {
	for _, c := range []string{"flac", "alac", "ape", "wavpack", "dsd_lsbf", "pcm_s24le", "truehd"} {
		if !IsLosslessCodec(c) {
			t.Errorf("%s should be lossless", c)
		}
	}
	for _, c := range []string{"mp3", "aac", "wmav2", "vorbis", "opus"} {
		if IsLosslessCodec(c) {
			t.Errorf("%s should be lossy", c)
		}
	}
}

func TestSafeJoin(t *testing.T) {
	root := "/music"
	if got, err := safeJoin(root, "Artist/Album/01.flac"); err != nil || got != "/music/Artist/Album/01.flac" {
		t.Fatalf("unexpected join: %q %v", got, err)
	}
	for _, bad := range []string{"../etc/passwd", "a/../../etc/passwd", "/../../etc/passwd", "", "."} {
		if _, err := safeJoin(root, bad); err == nil {
			t.Errorf("path %q should be rejected", bad)
		}
	}
}

func TestLooksSyncedLyrics(t *testing.T) {
	if !LooksSyncedLyrics("[00:12.34]Hello\n[00:15.00]World") {
		t.Fatal("expected synced lyrics")
	}
	if LooksSyncedLyrics("Just a plain line\nAnother line") {
		t.Fatal("plain lyrics must not be treated as synced")
	}
}

func TestChooseFolderImage(t *testing.T) {
	imgs := []string{"/m/back.jpg", "/m/random.png", "/m/folder.jpg", "/m/cover.jpg"}
	if got := chooseFolderImage(imgs); got != "/m/cover.jpg" {
		t.Fatalf("got %s", got)
	}
	imgs = []string{"/m/back.jpg", "/m/art.png"}
	if got := chooseFolderImage(imgs); got != "/m/art.png" {
		t.Fatalf("got %s", got)
	}
}
