package library

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"time"
	stdunicode "unicode"
	"unicode/utf8"

	"golang.org/x/text/encoding/simplifiedchinese"
	"golang.org/x/text/encoding/unicode"
	"golang.org/x/text/transform"

	"vega/internal/model"
	"vega/internal/store"
)

// SubtitleService turns external, embedded and uploaded subtitles into WebVTT
// on demand. Generated WebVTT is cached on the SSD so embedded tracks (which
// require reading the whole video) are only extracted once.
type SubtitleService struct {
	db        *store.Store
	ffmpeg    string
	uploadDir string
	cacheDir  string
}

func NewSubtitleService(db *store.Store, ffmpeg, dataDir string) (*SubtitleService, error) {
	uploadDir := filepath.Join(dataDir, "subtitles")
	cacheDir := filepath.Join(dataDir, "subcache")
	if err := os.MkdirAll(uploadDir, 0o750); err != nil {
		return nil, err
	}
	if err := os.MkdirAll(cacheDir, 0o750); err != nil {
		return nil, err
	}
	return &SubtitleService{db: db, ffmpeg: ffmpeg, uploadDir: uploadDir, cacheDir: cacheDir}, nil
}

// VTT returns the WebVTT document for one subtitle track.
func (s *SubtitleService) VTT(ctx context.Context, mediaID, subID int64) ([]byte, error) {
	row, err := s.db.SubtitleRowByID(ctx, mediaID, subID)
	if err != nil {
		return nil, err
	}
	mf, err := s.db.MediaFile(ctx, mediaID)
	if err != nil {
		return nil, err
	}
	switch row.Source {
	case "uploaded":
		path := filepath.Join(s.uploadDir, fmt.Sprint(mediaID), row.FileName)
		data, err := os.ReadFile(path)
		if err != nil {
			return nil, errors.New("字幕文件不存在")
		}
		return data, nil
	case "external":
		src := filepath.Join(filepath.Dir(mf.FilePath), row.FileName)
		st, err := os.Stat(src)
		if err != nil {
			return nil, errors.New("外挂字幕文件不存在，请重新扫描")
		}
		key := fmt.Sprintf("e_%d_%d_%d.vtt", subID, st.ModTime().Unix(), st.Size())
		if data, err := os.ReadFile(filepath.Join(s.cacheDir, key)); err == nil && len(data) > 0 {
			return data, nil
		}
		if st.Size() > 30<<20 {
			return nil, errors.New("字幕文件过大")
		}
		raw, err := os.ReadFile(src)
		if err != nil {
			return nil, errors.New("读取字幕文件失败")
		}
		vtt, err := convertSubtitle(ctx, s.ffmpeg, s.cacheDir, raw, row.Format)
		if err != nil {
			return nil, err
		}
		_ = writeFileAtomic(filepath.Join(s.cacheDir, key), vtt)
		return vtt, nil
	case "embedded":
		key := fmt.Sprintf("i_%d_%d_%d.vtt", subID, mf.Mtime, mf.Size)
		if data, err := os.ReadFile(filepath.Join(s.cacheDir, key)); err == nil && len(data) > 0 {
			return data, nil
		}
		if !store.SubtitleConvertible(row.Format) {
			return nil, errors.New("这是图形字幕，无法转换为网页文本字幕")
		}
		cctx, cancel := context.WithTimeout(ctx, 10*time.Minute)
		defer cancel()
		cmd := exec.CommandContext(cctx, s.ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error",
			"-i", mf.FilePath, "-map", fmt.Sprintf("0:s:%d", row.StreamIndex), "-c:s", "webvtt", "-f", "webvtt", "-")
		var stdout, stderr limitedBuffer
		cmd.Stdout = &stdout
		cmd.Stderr = &stderr
		if err := cmd.Run(); err != nil {
			return nil, errors.New("提取内嵌字幕失败：" + stderr.String())
		}
		vtt := normalizeVTT(stdout.buf.Bytes())
		if len(bytes.TrimSpace(vtt)) <= len("WEBVTT") {
			return nil, errors.New("该内嵌字幕没有可显示的文本")
		}
		_ = writeFileAtomic(filepath.Join(s.cacheDir, key), vtt)
		return vtt, nil
	}
	return nil, errors.New("未知的字幕来源")
}

// Upload converts an uploaded .srt/.vtt/.ass/.ssa file to WebVTT, stores it
// under /data/subtitles/<mediaID>/ and registers it for the media.
func (s *SubtitleService) Upload(ctx context.Context, mediaID int64, filename string, data []byte) (model.Subtitle, error) {
	mf, err := s.db.MediaFile(ctx, mediaID)
	if err != nil {
		return model.Subtitle{}, err
	}
	if mf.Kind != "video" {
		return model.Subtitle{}, errors.New("只有视频支持上传字幕")
	}
	if len(data) == 0 {
		return model.Subtitle{}, errors.New("字幕文件是空的")
	}
	if len(data) > 5<<20 {
		return model.Subtitle{}, errors.New("字幕文件不能超过 5 MB")
	}
	base := filepath.Base(strings.ReplaceAll(filename, "\\", "/"))
	ext := strings.ToLower(strings.TrimPrefix(filepath.Ext(base), "."))
	switch ext {
	case "srt", "vtt", "ass", "ssa":
	default:
		return model.Subtitle{}, errors.New("只支持 .srt、.vtt、.ass、.ssa 字幕文件")
	}
	vtt, err := convertSubtitle(ctx, s.ffmpeg, s.cacheDir, data, ext)
	if err != nil {
		return model.Subtitle{}, err
	}
	dir := filepath.Join(s.uploadDir, fmt.Sprint(mediaID))
	if err := os.MkdirAll(dir, 0o750); err != nil {
		return model.Subtitle{}, err
	}
	var rb [8]byte
	_, _ = rand.Read(rb[:])
	fileName := hex.EncodeToString(rb[:]) + ".vtt"
	if err := writeFileAtomic(filepath.Join(dir, fileName), vtt); err != nil {
		return model.Subtitle{}, err
	}
	label := strings.TrimSpace(strings.TrimSuffix(base, filepath.Ext(base)))
	if label == "" {
		label = "上传字幕"
	}
	if r := []rune(label); len(r) > 60 {
		label = string(r[:60])
	}
	lang := detectLangFromName(label)
	return s.db.InsertUploadedSubtitle(ctx, mediaID, label, lang, fileName)
}

// Delete removes an uploaded subtitle and its stored file.
func (s *SubtitleService) Delete(ctx context.Context, mediaID, subID int64) error {
	row, err := s.db.DeleteUploadedSubtitle(ctx, mediaID, subID)
	if err != nil {
		return err
	}
	_ = os.Remove(filepath.Join(s.uploadDir, fmt.Sprint(mediaID), row.FileName))
	return nil
}

// ---------- conversion helpers ----------

var (
	srtTimeRe = regexp.MustCompile(`(\d{1,2}:\d{2}:\d{2}),(\d{3})`)
	srtCueRe  = regexp.MustCompile(`(\d{1,2}:\d{2}:\d{2}[.,]\d{3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[.,]\d{3})`)
	assTagRe  = regexp.MustCompile(`\{\\[^}]*\}`)
)

func convertSubtitle(ctx context.Context, ffmpeg, tmpDir string, raw []byte, format string) ([]byte, error) {
	format = strings.ToLower(strings.TrimPrefix(format, "."))
	if format == "subrip" {
		format = "srt"
	}
	if format == "webvtt" {
		format = "vtt"
	}
	text := decodeSubtitleText(raw)
	switch format {
	case "vtt":
		return normalizeVTT([]byte(text)), nil
	case "srt":
		return srtToVTT(text)
	case "ass", "ssa":
		return assToVTT(ctx, ffmpeg, tmpDir, []byte(text), format)
	default:
		return nil, errors.New("不支持的字幕格式")
	}
}

func decodeSubtitleText(raw []byte) string {
	if len(raw) >= 2 {
		if raw[0] == 0xFF && raw[1] == 0xFE {
			if out, _, err := transform.Bytes(unicode.UTF16(unicode.LittleEndian, unicode.UseBOM).NewDecoder(), raw); err == nil {
				return string(out)
			}
		}
		if raw[0] == 0xFE && raw[1] == 0xFF {
			if out, _, err := transform.Bytes(unicode.UTF16(unicode.BigEndian, unicode.UseBOM).NewDecoder(), raw); err == nil {
				return string(out)
			}
		}
	}
	raw = bytes.TrimPrefix(raw, []byte{0xEF, 0xBB, 0xBF})
	if utf8.Valid(raw) {
		return string(raw)
	}
	if out, _, err := transform.Bytes(simplifiedchinese.GB18030.NewDecoder(), raw); err == nil {
		return string(out)
	}
	return strings.ToValidUTF8(string(raw), "")
}

func normalizeVTT(data []byte) []byte {
	text := string(data)
	text = strings.TrimPrefix(text, "\uFEFF")
	text = strings.ReplaceAll(text, "\r\n", "\n")
	text = strings.ReplaceAll(text, "\r", "\n")
	trimmed := strings.TrimSpace(text)
	if !strings.HasPrefix(trimmed, "WEBVTT") {
		trimmed = "WEBVTT\n\n" + trimmed
	}
	return []byte(trimmed + "\n")
}

func srtToVTT(text string) ([]byte, error) {
	text = strings.TrimPrefix(text, "\uFEFF")
	text = strings.ReplaceAll(text, "\r\n", "\n")
	text = strings.ReplaceAll(text, "\r", "\n")
	if !srtCueRe.MatchString(text) {
		return nil, errors.New("字幕文件里没有找到时间轴")
	}
	var b strings.Builder
	b.WriteString("WEBVTT\n\n")
	for _, line := range strings.Split(text, "\n") {
		line = strings.TrimRight(line, " \t")
		if strings.Contains(line, "-->") {
			line = srtTimeRe.ReplaceAllString(line, "$1.$2")
			line = strings.ReplaceAll(line, ",", ".")
			line = strings.TrimSpace(line)
		} else if strings.HasPrefix(strings.TrimSpace(line), "{") {
			line = assTagRe.ReplaceAllString(line, "")
		}
		b.WriteString(line)
		b.WriteByte('\n')
	}
	out := b.String()
	// collapse 3+ blank lines to one blank line
	for strings.Contains(out, "\n\n\n") {
		out = strings.ReplaceAll(out, "\n\n\n", "\n\n")
	}
	return []byte(out), nil
}

func assToVTT(ctx context.Context, ffmpeg, tmpDir string, data []byte, format string) ([]byte, error) {
	tmp, err := os.CreateTemp(tmpDir, ".sub-*."+format)
	if err != nil {
		return nil, err
	}
	tmpPath := tmp.Name()
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		_ = os.Remove(tmpPath)
		return nil, err
	}
	tmp.Close()
	defer os.Remove(tmpPath)
	cctx, cancel := context.WithTimeout(ctx, 60*time.Second)
	defer cancel()
	cmd := exec.CommandContext(cctx, ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-i", tmpPath, "-f", "webvtt", "-")
	var stdout, stderr limitedBuffer
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		return nil, errors.New("字幕转换失败：" + stderr.String())
	}
	vtt := normalizeVTT(stdout.buf.Bytes())
	if len(bytes.TrimSpace(vtt)) <= len("WEBVTT") {
		return nil, errors.New("字幕文件里没有可显示的文本")
	}
	return vtt, nil
}

func detectLangFromName(label string) string {
	parts := strings.FieldsFunc(strings.ToLower(label), func(r rune) bool {
		return r == '.' || r == '_' || r == '-' || r == ' ' || r == '[' || r == ']' || r == '(' || r == ')'
	})
	for i := len(parts) - 1; i >= 0; i-- {
		if l := normalizeLang(parts[i]); l != "" {
			return l
		}
	}
	// A purely Chinese file name such as "我的字幕" is a Chinese subtitle.
	for _, r := range label {
		if stdunicode.Is(stdunicode.Han, r) {
			return "zh"
		}
	}
	return ""
}
