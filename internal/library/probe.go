package library

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"vega/internal/model"
)

var videoExts = map[string]bool{
	".mp4": true, ".m4v": true, ".mov": true, ".mkv": true, ".webm": true, ".avi": true,
	".wmv": true, ".flv": true, ".ts": true, ".m2ts": true, ".mts": true, ".mpg": true,
	".mpeg": true, ".m2v": true, ".3gp": true, ".ogv": true, ".rmvb": true, ".rm": true,
	".asf": true, ".vob": true, ".divx": true, ".f4v": true,
}

var audioExts = map[string]bool{
	".mp3": true, ".flac": true, ".m4a": true, ".m4b": true, ".aac": true, ".ogg": true,
	".oga": true, ".opus": true, ".wav": true, ".wave": true, ".aiff": true, ".aif": true,
	".aifc": true, ".ape": true, ".wv": true, ".wma": true, ".asf": true, ".dsf": true,
	".dff": true, ".mka": true, ".mpc": true, ".tta": true, ".tak": true, ".spx": true,
	".ac3": true, ".dts": true, ".m2a": true, ".mp2": true,
}

var imageExts = map[string]bool{
	".jpg": true, ".jpeg": true, ".png": true, ".webp": true, ".bmp": true, ".gif": true,
}

var subExts = map[string]bool{".srt": true, ".vtt": true, ".ass": true, ".ssa": true}

func IsVideoExt(ext string) bool { return videoExts[strings.ToLower(ext)] }
func IsAudioExt(ext string) bool { return audioExts[strings.ToLower(ext)] }
func IsImageExt(ext string) bool { return imageExts[strings.ToLower(ext)] }
func IsSubExt(ext string) bool   { return subExts[strings.ToLower(ext)] }

// IsMediaExt reports whether ext belongs to a library's media files.
func IsMediaExt(library, ext string) bool {
	switch library {
	case model.LibraryAudiobooks:
		return IsAudioExt(ext)
	default:
		return IsVideoExt(ext)
	}
}

// titleFromName returns the filename without its extension.
func titleFromName(name string) string {
	base := filepath.Base(name)
	ext := filepath.Ext(base)
	title := strings.TrimSuffix(base, ext)
	title = strings.TrimSpace(title)
	if title == "" {
		return base
	}
	return title
}

type ProbeSubtitle struct {
	Index   int // ordinal among subtitle streams (ffmpeg -map 0:s:<index>)
	Codec   string
	Lang    string
	Title   string
	Default bool
	Forced  bool
}

type ProbeResult struct {
	DurationMS     int64
	Container      string
	VideoCodec     string
	AudioCodec     string
	Width          int
	Height         int
	HDR            bool
	HasVideo       bool
	HasAudio       bool
	HasEmbeddedArt bool
	Subtitles      []ProbeSubtitle
	Title          string
}

type ffprobeOutput struct {
	Format struct {
		Duration   string         `json:"duration"`
		FormatName string         `json:"format_name"`
		Tags       map[string]any `json:"tags"`
	} `json:"format"`
	Streams []struct {
		CodecType   string         `json:"codec_type"`
		CodecName   string         `json:"codec_name"`
		Width       int            `json:"width"`
		Height      int            `json:"height"`
		Duration    string         `json:"duration"`
		Tags        map[string]any `json:"tags"`
		ColorTrans  string         `json:"color_transfer"`
		Disposition struct {
			AttachedPic int `json:"attached_pic"`
			Default     int `json:"default"`
			Forced      int `json:"forced"`
		} `json:"disposition"`
	} `json:"streams"`
}

func tagString(tags map[string]any, key string) string {
	for k, v := range tags {
		if strings.EqualFold(k, key) && v != nil {
			return strings.TrimSpace(fmt.Sprint(v))
		}
	}
	return ""
}

// ProbeMedia runs ffprobe and extracts the fields Vega needs for playback,
// thumbnails and subtitle discovery.
func ProbeMedia(ctx context.Context, ffprobe, abs string) (ProbeResult, error) {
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
	res := ProbeResult{}
	if f, err := strconv.ParseFloat(out.Format.Duration, 64); err == nil && f > 0 {
		res.DurationMS = int64(f * 1000)
	}
	res.Container = friendlyContainer(out.Format.FormatName, filepath.Ext(abs))
	res.Title = tagString(out.Format.Tags, "title")

	subOrdinal := 0
	for _, st := range out.Streams {
		switch st.CodecType {
		case "video":
			if st.Disposition.AttachedPic == 1 {
				res.HasEmbeddedArt = true
				continue
			}
			// Cover art stored as a normal video stream in audio files.
			if isArtCodec(st.CodecName) && st.Width <= 4000 && !res.HasVideo {
				if res.AudioCodec == "" || isArtCodec(st.CodecName) {
					res.HasEmbeddedArt = true
					continue
				}
			}
			if !res.HasVideo {
				res.HasVideo = true
				res.VideoCodec = strings.ToLower(st.CodecName)
				res.Width, res.Height = st.Width, st.Height
				res.HDR = isHDRTransfer(st.ColorTrans)
				if res.DurationMS == 0 {
					if f, err := strconv.ParseFloat(st.Duration, 64); err == nil && f > 0 {
						res.DurationMS = int64(f * 1000)
					}
				}
			}
		case "audio":
			if !res.HasAudio {
				res.HasAudio = true
				res.AudioCodec = strings.ToLower(st.CodecName)
			}
		case "subtitle":
			ps := ProbeSubtitle{
				Index:   subOrdinal,
				Codec:   strings.ToLower(st.CodecName),
				Lang:    strings.ToLower(tagString(st.Tags, "language")),
				Title:   tagString(st.Tags, "title"),
				Default: st.Disposition.Default == 1,
				Forced:  st.Disposition.Forced == 1,
			}
			res.Subtitles = append(res.Subtitles, ps)
			subOrdinal++
		}
	}
	return res, nil
}

// isHDRTransfer reports whether the transfer characteristic is PQ (HDR10) or HLG.
func isHDRTransfer(transfer string) bool {
	switch strings.ToLower(strings.TrimSpace(transfer)) {
	case "smpte2084", "arib-std-b67":
		return true
	}
	return false
}

func isArtCodec(codec string) bool {
	switch strings.ToLower(codec) {
	case "mjpeg", "png", "bmp", "webp", "gif", "jpegls":
		return true
	}
	return false
}

func friendlyContainer(formatName, ext string) string {
	f := strings.ToLower(formatName)
	ext = strings.ToLower(ext)
	switch {
	case strings.Contains(f, "matroska") && strings.Contains(f, "webm"):
		// FFmpeg reports the Matroska/WebM family as "matroska,webm" for both,
		// so only the file extension can tell a .webm from a .mkv / .mka.
		if ext == ".webm" {
			return "WebM"
		}
		return "MKV"
	case strings.Contains(f, "matroska"):
		return "MKV"
	case strings.Contains(f, "mp4") || strings.Contains(f, "mov") || strings.Contains(f, "m4a"):
		return "MP4"
	case strings.Contains(f, "avi"):
		return "AVI"
	case strings.Contains(f, "mpegts"):
		return "TS"
	case strings.Contains(f, "mpeg"):
		return "MPEG"
	case strings.Contains(f, "flv"):
		return "FLV"
	case strings.Contains(f, "asf"):
		return "ASF"
	case strings.Contains(f, "mp3"):
		return "MP3"
	case strings.Contains(f, "flac"):
		return "FLAC"
	case strings.Contains(f, "ogg"):
		return "OGG"
	case strings.Contains(f, "wav"):
		return "WAV"
	case strings.Contains(f, "aiff"):
		return "AIFF"
	case strings.Contains(f, "ape"):
		return "APE"
	case strings.Contains(f, "wavpack"):
		return "WavPack"
	case strings.Contains(f, "dsf"):
		return "DSF"
	case strings.Contains(f, "dsdiff"):
		return "DFF"
	default:
		if i := strings.Index(f, ","); i > 0 {
			f = f[:i]
		}
		if f == "" {
			return "未知"
		}
		return strings.ToUpper(f)
	}
}

// AudioPlayMode decides how an audio file reaches the browser.
//   - direct:    MP3 / AAC(M4A) / FLAC / PCM WAV play natively
//   - transcode: everything else is converted to MP3 160k once and cached on SSD
func AudioPlayMode(ext, codec string) string {
	ext = strings.ToLower(strings.TrimPrefix(ext, "."))
	codec = strings.ToLower(codec)
	switch ext {
	case "mp3":
		if codec == "mp3" {
			return "direct"
		}
	case "flac":
		if codec == "flac" {
			return "direct"
		}
	case "m4a", "m4b", "mp4":
		if codec == "aac" {
			return "direct"
		}
	case "wav", "wave":
		switch codec {
		case "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le":
			return "direct"
		}
	}
	return "transcode"
}

// VideoPlayMode decides how a video file reaches the browser.
//   - direct:    H.264 + AAC/MP3 in MP4/MOV, or VP8/VP9/AV1 + Opus/Vorbis in WebM
//   - remux:     H.264 in another container (MKV/TS/AVI...) -> MP4 with video copied,
//                audio copied if AAC/MP3 else transcoded to AAC (fast, no picture loss)
//   - transcode: anything else (HEVC, MPEG-2, WMV, ...) -> H.264/AAC MP4 (optionally VAAPI)
func VideoPlayMode(ext, vcodec, acodec string) string {
	ext = strings.ToLower(strings.TrimPrefix(ext, "."))
	vcodec = strings.ToLower(vcodec)
	acodec = strings.ToLower(acodec)
	audioOK := func(list ...string) bool {
		if acodec == "" {
			return true
		}
		for _, c := range list {
			if acodec == c {
				return true
			}
		}
		return false
	}
	switch ext {
	case "mp4", "m4v", "mov":
		if vcodec == "h264" && audioOK("aac", "mp3") {
			return "direct"
		}
	case "webm":
		if (vcodec == "vp8" || vcodec == "vp9" || vcodec == "av1") && audioOK("opus", "vorbis") {
			return "direct"
		}
	}
	if vcodec == "h264" {
		return "remux"
	}
	return "transcode"
}

func PlayModeLabel(mode string) string {
	switch mode {
	case "direct":
		return "直接播放"
	case "remux":
		return "转封装"
	case "transcode":
		return "转码"
	}
	return mode
}
