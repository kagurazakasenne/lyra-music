package config

import (
	"os"
	"strconv"
	"strings"
)

type Config struct {
	Version          string
	Port             string
	TLSPort          string
	TLSFingerprint   string
	DataDir          string
	MusicDir         string
	MusicDisplayRoot string
	CoverSize        int
	TranscodeCacheMB int64
	HotCacheMB       int64
	SessionTTLDays   int
	CookieSecure     string
	TrustProxy       bool
	ArgonMemoryMiB   uint32
	ArgonTime        uint32
	ArgonThreads     uint8
	FFmpegPath       string
	FFprobePath      string
}

func Load() Config {
	return Config{
		Version:          env("LYRA_VERSION", "1.1.0"),
		Port:             env("PORT", "8080"),
		TLSPort:          env("TLS_PORT", "8443"),
		DataDir:          env("DATA_DIR", "/data"),
		MusicDir:         env("MUSIC_DIR", "/music"),
		MusicDisplayRoot: env("MUSIC_DISPLAY_ROOT", "/music"),
		CoverSize:        envInt("COVER_SIZE", 640),
		TranscodeCacheMB: int64(envInt("TRANSCODE_CACHE_MB", 2048)),
		HotCacheMB:       int64(envInt("HOT_CACHE_MB", 2048)),
		SessionTTLDays:   envInt("SESSION_TTL_DAYS", 30),
		CookieSecure:     strings.ToLower(env("COOKIE_SECURE", "auto")),
		TrustProxy:       envBool("TRUST_PROXY", false),
		ArgonMemoryMiB:   uint32(envInt("ARGON_MEMORY_MIB", 64)),
		ArgonTime:        uint32(envInt("ARGON_TIME", 3)),
		ArgonThreads:     uint8(envInt("ARGON_THREADS", 4)),
		FFmpegPath:       env("FFMPEG_PATH", "ffmpeg"),
		FFprobePath:      env("FFPROBE_PATH", "ffprobe"),
	}
}

func env(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func envInt(key string, fallback int) int {
	v, err := strconv.Atoi(env(key, ""))
	if err != nil || v <= 0 {
		return fallback
	}
	return v
}

func envBool(key string, fallback bool) bool {
	v := strings.ToLower(env(key, ""))
	switch v {
	case "1", "true", "yes", "on":
		return true
	case "0", "false", "no", "off":
		return false
	default:
		return fallback
	}
}
