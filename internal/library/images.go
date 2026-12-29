package library

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"image"
	"image/jpeg"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"golang.org/x/image/draw"
	_ "golang.org/x/image/bmp"
	_ "golang.org/x/image/webp"
)

const (
	coverSize  = 640
	thumbWidth = 480
)

// ImageStore keeps generated thumbnails and covers on the SSD (/data/images).
// Keys are deterministic from the source identity (path + mtime + size) so a
// changed file naturally gets a new key and the old one is garbage collected.
type ImageStore struct {
	dir    string
	ffmpeg string
}

func NewImageStore(dir, ffmpeg string) (*ImageStore, error) {
	if err := os.MkdirAll(dir, 0o750); err != nil {
		return nil, err
	}
	return &ImageStore{dir: dir, ffmpeg: ffmpeg}, nil
}

func (s *ImageStore) Dir() string            { return s.dir }
func (s *ImageStore) Path(key string) string { return filepath.Join(s.dir, key) }

func (s *ImageStore) Exists(key string) bool {
	if key == "" {
		return false
	}
	st, err := os.Stat(s.Path(key))
	return err == nil && st.Size() > 0
}

// VideoThumb extracts one frame and saves it as a JPEG (width 480, aspect kept).
func (s *ImageStore) VideoThumb(ctx context.Context, key, abs string, durationMS int64) bool {
	if s.Exists(key) {
		return true
	}
	sec := 0.0
	if durationMS > 20000 {
		sec = float64(durationMS) / 1000 * 0.1
		if sec > 10 {
			sec = 10
		}
	}
	if s.ffmpegImage(ctx, abs, key, sec, fmt.Sprintf("scale=%d:-2", thumbWidth)) {
		return true
	}
	if sec > 0 {
		return s.ffmpegImage(ctx, abs, key, 0, fmt.Sprintf("scale=%d:-2", thumbWidth))
	}
	return false
}

// FolderCover caches a folder image. square=true crops to a square (used for
// audiobooks); otherwise the aspect ratio is kept with a 640px long edge.
func (s *ImageStore) FolderCover(ctx context.Context, key, abs string, square bool) bool {
	if s.Exists(key) {
		return true
	}
	st, err := os.Stat(abs)
	if err == nil && st.Size() <= 80<<20 {
		if data, err := os.ReadFile(abs); err == nil {
			if jpg, err := resizeImage(data, coverSize, square); err == nil {
				if writeFileAtomic(s.Path(key), jpg) == nil {
					return true
				}
			}
		}
	}
	filter := fmt.Sprintf("scale=%d:%d:force_original_aspect_ratio=decrease", coverSize, coverSize)
	if square {
		filter = fmt.Sprintf("scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d", coverSize, coverSize, coverSize, coverSize)
	}
	return s.ffmpegImage(ctx, abs, key, 0, filter)
}

// EmbeddedCover extracts the first attached picture of an audio file and
// saves it as a square JPEG.
func (s *ImageStore) EmbeddedCover(ctx context.Context, key, abs string) bool {
	if s.Exists(key) {
		return true
	}
	filter := fmt.Sprintf("scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d", coverSize, coverSize, coverSize, coverSize)
	return s.ffmpegImage(ctx, abs, key, 0, filter, "-map", "0:v:0")
}

func (s *ImageStore) ffmpegImage(ctx context.Context, src, key string, ss float64, filter string, extra ...string) bool {
	tmp, err := os.CreateTemp(s.dir, ".img-*.jpg")
	if err != nil {
		return false
	}
	tmpPath := tmp.Name()
	tmp.Close()
	defer os.Remove(tmpPath)

	cctx, cancel := context.WithTimeout(ctx, 90*time.Second)
	defer cancel()
	args := []string{"-nostdin", "-hide_banner", "-loglevel", "error", "-y"}
	if ss > 0 {
		args = append(args, "-ss", fmt.Sprintf("%.2f", ss))
	}
	args = append(args, "-i", src)
	args = append(args, extra...)
	args = append(args, "-frames:v", "1", "-vf", filter, "-q:v", "3", "-f", "image2", tmpPath)
	cmd := exec.CommandContext(cctx, s.ffmpeg, args...)
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		return false
	}
	st, err := os.Stat(tmpPath)
	if err != nil || st.Size() == 0 {
		return false
	}
	return os.Rename(tmpPath, s.Path(key)) == nil
}

func resizeImage(data []byte, size int, square bool) ([]byte, error) {
	img, _, err := image.Decode(bytes.NewReader(data))
	if err != nil {
		return nil, err
	}
	b := img.Bounds()
	w, h := b.Dx(), b.Dy()
	if w <= 0 || h <= 0 {
		return nil, errors.New("empty image")
	}
	var dst *image.RGBA
	if square {
		side := w
		if h < side {
			side = h
		}
		x0 := b.Min.X + (w-side)/2
		y0 := b.Min.Y + (h-side)/2
		src := image.Rect(x0, y0, x0+side, y0+side)
		dst = image.NewRGBA(image.Rect(0, 0, size, size))
		draw.CatmullRom.Scale(dst, dst.Bounds(), img, src, draw.Src, nil)
	} else {
		nw, nh := w, h
		if w >= h && w > size {
			nw = size
			nh = h * size / w
		} else if h > w && h > size {
			nh = size
			nw = w * size / h
		}
		if nw < 1 {
			nw = 1
		}
		if nh < 1 {
			nh = 1
		}
		dst = image.NewRGBA(image.Rect(0, 0, nw, nh))
		draw.CatmullRom.Scale(dst, dst.Bounds(), img, b, draw.Src, nil)
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, dst, &jpeg.Options{Quality: 84}); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

func writeFileAtomic(dst string, data []byte) error {
	tmp := dst + ".part"
	if err := os.WriteFile(tmp, data, 0o640); err != nil {
		return err
	}
	if err := os.Rename(tmp, dst); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

// GC removes images that are no longer referenced by any media thumbnail or
// folder cover. Recent files are kept so an in-flight scan is never disturbed.
func (s *ImageStore) GC(refs map[string]bool, minAge time.Duration) {
	entries, err := os.ReadDir(s.dir)
	if err != nil {
		return
	}
	cutoff := time.Now().Add(-minAge)
	for _, e := range entries {
		if e.IsDir() {
			continue
		}
		name := e.Name()
		if !strings.HasSuffix(strings.ToLower(name), ".jpg") {
			continue
		}
		if refs[name] {
			continue
		}
		info, err := e.Info()
		if err != nil || info.ModTime().After(cutoff) {
			continue
		}
		_ = os.Remove(filepath.Join(s.dir, name))
	}
}
