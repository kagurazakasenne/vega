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
	MoviesDir        string
	SeriesDir        string
	AudiobooksDir    string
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
	HWAccel          string // auto | off
}

func Load() Config {
	return Config{
		Version:          env("VEGA_VERSION", "1.1.0"),
		Port:             env("PORT", "8080"),
		TLSPort:          env("TLS_PORT", "8443"),
		DataDir:          env("DATA_DIR", "/data"),
		MoviesDir:        env("MOVIES_DIR", "/media/movies"),
		SeriesDir:        env("SERIES_DIR", "/media/series"),
		AudiobooksDir:    env("AUDIOBOOKS_DIR", "/media/audiobooks"),
		TranscodeCacheMB: int64(envInt("TRANSCODE_CACHE_MB", 8192)),
		HotCacheMB:       int64(envInt("HOT_CACHE_MB", 2048)),
		SessionTTLDays:   envInt("SESSION_TTL_DAYS", 30),
		CookieSecure:     strings.ToLower(env("COOKIE_SECURE", "auto")),
		TrustProxy:       envBool("TRUST_PROXY", false),
		ArgonMemoryMiB:   uint32(envInt("ARGON_MEMORY_MIB", 64)),
		ArgonTime:        uint32(envInt("ARGON_TIME", 3)),
		ArgonThreads:     uint8(envInt("ARGON_THREADS", 4)),
		FFmpegPath:       env("FFMPEG_PATH", "ffmpeg"),
		FFprobePath:      env("FFPROBE_PATH", "ffprobe"),
		HWAccel:          strings.ToLower(env("HWACCEL", "auto")),
	}
}

// DefaultDir returns the configured default root for a library type.
func (c Config) DefaultDir(library string) string {
	switch library {
	case "series":
		return c.SeriesDir
	case "audiobooks":
		return c.AudiobooksDir
	default:
		return c.MoviesDir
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
