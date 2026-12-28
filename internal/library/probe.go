package library

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/dhowden/tag"
)

var audioExts = map[string]bool{
	".mp3": true, ".flac": true, ".m4a": true, ".mp4": true, ".m4b": true, ".aac": true,
	".ogg": true, ".oga": true, ".opus": true, ".wav": true, ".wave": true, ".aiff": true,
	".aif": true, ".aifc": true, ".ape": true, ".wv": true, ".wma": true, ".asf": true,
	".dsf": true, ".dff": true, ".mka": true, ".mpc": true, ".tta": true, ".tak": true,
	".spx": true, ".ac3": true, ".dts": true, ".m2a": true, ".mp2": true,
}

var imageExts = map[string]bool{
	".jpg": true, ".jpeg": true, ".png": true, ".webp": true, ".bmp": true, ".gif": true,
}

var lrcTimestamp = regexp.MustCompile(`(?m)\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]`)

func IsAudioExt(ext string) bool { return audioExts[strings.ToLower(ext)] }
func IsImageExt(ext string) bool { return imageExts[strings.ToLower(ext)] }

func LooksSyncedLyrics(text string) bool { return lrcTimestamp.MatchString(text) }

type ProbeResult struct {
	Title       string
	Artist      string
	Album       string
	AlbumArtist string
	Genre       string
	Year        int
	TrackNo     int
	DiscNo      int
	Lyrics      string
	Codec       string
	Container   string
	DurationMS  int64
	Bitrate     int
	SampleRate  int
	Channels    int
	BitDepth    int
	HasPicture  bool
	Compilation bool
	Picture     *tag.Picture
}

type ffprobeOutput struct {
	Format struct {
		Duration   string         `json:"duration"`
		BitRate    string         `json:"bit_rate"`
		FormatName string         `json:"format_name"`
		Tags       map[string]any `json:"tags"`
	} `json:"format"`
	Streams []struct {
		CodecType        string         `json:"codec_type"`
		CodecName        string         `json:"codec_name"`
		SampleRate       string         `json:"sample_rate"`
		Channels         int            `json:"channels"`
		BitRate          string         `json:"bit_rate"`
		BitsPerRawSample string         `json:"bits_per_raw_sample"`
		BitsPerSample    int            `json:"bits_per_sample"`
		Duration         string         `json:"duration"`
		Tags             map[string]any `json:"tags"`
		Disposition      struct {
			AttachedPic int `json:"attached_pic"`
		} `json:"disposition"`
	} `json:"streams"`
}

func normKey(k string) string {
	k = strings.ToLower(strings.TrimSpace(k))
	k = strings.NewReplacer("_", "", "-", "", " ", "").Replace(k)
	return k
}

func tagsToMap(tags map[string]any) map[string]string {
	out := make(map[string]string, len(tags))
	for k, v := range tags {
		if v == nil {
			continue
		}
		out[normKey(k)] = strings.TrimSpace(fmt.Sprint(v))
	}
	return out
}

func firstTag(m map[string]string, keys ...string) string {
	for _, k := range keys {
		if v := strings.TrimSpace(m[normKey(k)]); v != "" {
			return v
		}
	}
	return ""
}

func parseIntLoose(s string) int {
	s = strings.TrimSpace(s)
	if s == "" {
		return 0
	}
	if i := strings.IndexAny(s, "/-"); i > 0 {
		s = s[:i]
	}
	n, _ := strconv.Atoi(strings.TrimSpace(s))
	return n
}

func parseYear(s string) int {
	for i := 0; i+4 <= len(s); i++ {
		if s[i] >= '0' && s[i] <= '9' {
			y, err := strconv.Atoi(s[i : i+4])
			if err == nil && y >= 1000 && y <= 2999 {
				return y
			}
		}
	}
	return 0
}

func ProbeFile(ctx context.Context, ffprobe, abs string, ext string) (ProbeResult, error) {
	ext = strings.ToLower(strings.TrimPrefix(ext, "."))
	pctx, cancel := context.WithTimeout(ctx, 90*time.Second)
	defer cancel()
	cmd := exec.CommandContext(pctx, ffprobe, "-v", "error", "-print_format", "json", "-show_format", "-show_streams", abs)
	var stdout, stderr bytes.Buffer
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		msg := strings.TrimSpace(stderr.String())
		if msg == "" {
			msg = err.Error()
		}
		return ProbeResult{}, fmt.Errorf("ffprobe: %s", msg)
	}
	var out ffprobeOutput
	if err := json.Unmarshal(stdout.Bytes(), &out); err != nil {
		return ProbeResult{}, fmt.Errorf("ffprobe json: %w", err)
	}

	tags := tagsToMap(out.Format.Tags)
	res := ProbeResult{}
	res.Codec = ""
	audioIdx := -1
	for i, st := range out.Streams {
		if st.Disposition.AttachedPic == 1 {
			res.HasPicture = true
			continue
		}
		if st.CodecType == "audio" && audioIdx < 0 {
			audioIdx = i
		}
	}
	// Some containers (e.g. MP3/FLAC) mark cover art as a video stream without
	// attached_pic, so also accept any video stream that carries an image codec.
	if !res.HasPicture {
		for _, st := range out.Streams {
			if st.CodecType == "video" && (st.CodecName == "mjpeg" || st.CodecName == "png" || st.CodecName == "bmp" || st.CodecName == "webp") {
				res.HasPicture = true
				break
			}
		}
	}
	if audioIdx >= 0 {
		st := out.Streams[audioIdx]
		res.Codec = st.CodecName
		res.SampleRate, _ = strconv.Atoi(st.SampleRate)
		res.Channels = st.Channels
		res.Bitrate, _ = strconv.Atoi(st.BitRate)
		res.BitDepth = st.BitsPerSample
		if res.BitDepth == 0 {
			res.BitDepth, _ = strconv.Atoi(st.BitsPerRawSample)
		}
		if res.DurationMS == 0 {
			if f, err := strconv.ParseFloat(st.Duration, 64); err == nil && f > 0 {
				res.DurationMS = int64(f * 1000)
			}
		}
		// Stream tags fill gaps without overriding container-level tags.
		for k, v := range tagsToMap(st.Tags) {
			if _, ok := tags[k]; !ok {
				tags[k] = v
			}
		}
	}
	if res.Bitrate == 0 {
		res.Bitrate, _ = strconv.Atoi(out.Format.BitRate)
	}
	if f, err := strconv.ParseFloat(out.Format.Duration, 64); err == nil && f > 0 {
		res.DurationMS = int64(f * 1000)
	}
	res.Container = friendlyContainer(out.Format.FormatName)

	// Generic tags from ffprobe (covers APE, WMA, WavPack, DSF, AIFF, ...).
	res.Title = firstTag(tags, "title")
	res.Artist = firstTag(tags, "artist")
	res.Album = firstTag(tags, "album")
	res.AlbumArtist = firstTag(tags, "album_artist", "albumartist", "album artist")
	res.Genre = firstTag(tags, "genre")
	res.Year = parseYear(firstTag(tags, "date", "year", "originaldate"))
	res.TrackNo = parseIntLoose(firstTag(tags, "track", "tracknumber"))
	res.DiscNo = parseIntLoose(firstTag(tags, "disc", "discnumber"))
	res.Lyrics = firstTag(tags, "lyrics", "unsyncedlyrics", "unsynced_lyrics", "lyric", "©lyr")
	comp := strings.ToLower(firstTag(tags, "compilation", "tcmp"))
	res.Compilation = comp == "1" || comp == "true" || comp == "yes"

	// Richer tag support for MP3 / FLAC / M4A / OGG via dhowden/tag. It also
	// exposes embedded lyrics and pictures consistently across those formats.
	if f, err := os.Open(abs); err == nil {
		if m, err := tag.ReadFrom(f); err == nil {
			if v := strings.TrimSpace(m.Title()); v != "" {
				res.Title = v
			}
			if v := strings.TrimSpace(m.Artist()); v != "" {
				res.Artist = v
			}
			if v := strings.TrimSpace(m.Album()); v != "" {
				res.Album = v
			}
			if v := strings.TrimSpace(m.AlbumArtist()); v != "" {
				res.AlbumArtist = v
			}
			if v := strings.TrimSpace(m.Genre()); v != "" {
				res.Genre = v
			}
			if y := m.Year(); y > 0 {
				res.Year = y
			}
			if n, _ := m.Track(); n > 0 {
				res.TrackNo = n
			}
			if n, _ := m.Disc(); n > 0 {
				res.DiscNo = n
			}
			if v := strings.TrimSpace(m.Lyrics()); v != "" {
				res.Lyrics = v
			}
			if pic := m.Picture(); pic != nil && len(pic.Data) > 0 {
				res.Picture = pic
				res.HasPicture = true
			}
		}
		f.Close()
	}
	return res, nil
}

func friendlyContainer(formatName string) string {
	f := strings.ToLower(formatName)
	switch {
	case strings.Contains(f, "mp3"):
		return "MP3"
	case strings.Contains(f, "flac"):
		return "FLAC"
	case strings.Contains(f, "mp4") || strings.Contains(f, "m4a"):
		return "MP4 / M4A"
	case strings.Contains(f, "ogg"):
		return "OGG"
	case strings.Contains(f, "wav") && !strings.Contains(f, "wavpack"):
		return "WAV"
	case strings.Contains(f, "aiff"):
		return "AIFF"
	case strings.Contains(f, "ape"):
		return "APE"
	case strings.Contains(f, "asf"):
		return "ASF / WMA"
	case strings.Contains(f, "dsf"):
		return "DSF"
	case strings.Contains(f, "dsdiff") || f == "dff":
		return "DFF"
	case strings.Contains(f, "matroska"):
		return "MKA"
	case strings.Contains(f, "wavpack"):
		return "WavPack"
	case strings.Contains(f, "musepack"):
		return "Musepack"
	default:
		if i := strings.Index(f, ","); i > 0 {
			f = f[:i]
		}
		if f == "" {
			return "未知容器"
		}
		return strings.ToUpper(f)
	}
}

// NeedsTranscode reports whether the browser can play this format directly.
// Everything else is converted on demand (lossless -> FLAC, lossy -> MP3).
func NeedsTranscode(ext, codec string) bool {
	ext = strings.ToLower(strings.TrimPrefix(ext, "."))
	codec = strings.ToLower(codec)
	switch ext {
	case "mp3":
		return codec != "mp3"
	case "flac":
		return codec != "flac"
	case "m4a", "mp4", "m4b":
		return codec != "aac" && codec != "mp3"
	case "ogg", "oga", "opus":
		return codec != "vorbis" && codec != "opus"
	case "wav", "wave":
		switch codec {
		case "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_u8", "pcm_f32le", "pcm_f64le":
			return false
		default:
			return true
		}
	default:
		return true
	}
}

func IsLosslessCodec(codec string) bool {
	codec = strings.ToLower(codec)
	if strings.HasPrefix(codec, "pcm_") || strings.HasPrefix(codec, "dsd_") {
		return true
	}
	switch codec {
	case "flac", "alac", "ape", "wavpack", "tta", "tak", "mlp", "truehd", "wmalossless":
		return true
	}
	return false
}

func IsDSDCodec(codec string) bool {
	return strings.HasPrefix(strings.ToLower(codec), "dsd_")
}

func ReadTextFile(path string, maxBytes int64) (string, error) {
	st, err := os.Stat(path)
	if err != nil {
		return "", err
	}
	if st.Size() > maxBytes {
		return "", errors.New("text file too large")
	}
	b, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	b = bytes.TrimPrefix(b, []byte{0xEF, 0xBB, 0xBF})
	s := strings.ReplaceAll(string(b), "\r\n", "\n")
	s = strings.ReplaceAll(s, "\r", "\n")
	return strings.TrimSpace(s), nil
}

func CleanExt(path string) string {
	return strings.ToLower(strings.TrimPrefix(filepath.Ext(path), "."))
}
