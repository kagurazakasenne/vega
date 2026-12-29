package library

import (
	"context"
	"crypto/sha1"
	"encoding/hex"
	"errors"
	"fmt"
	"log/slog"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"vega/internal/config"
	"vega/internal/model"
	"vega/internal/store"
)

var ignoredDirNames = map[string]bool{
	"@eaDir": true, "@Recycle": true, "#recycle": true, "$RECYCLE.BIN": true,
	"System Volume Information": true, "lost+found": true, "node_modules": true,
	"__MACOSX": true, "Time Machine": true, ".#recycle": true,
}

func isIgnoredName(name string) bool {
	if name == "" || strings.HasPrefix(name, ".") {
		return true
	}
	return ignoredDirNames[name]
}

// Scanner indexes the three media libraries. It only runs when an admin
// explicitly starts it; nothing else in the process walks the media disks.
type Scanner struct {
	cfg    config.Config
	db     *store.Store
	images *ImageStore

	mu      sync.Mutex
	running bool
	status  model.ScanStatus
}

func NewScanner(cfg config.Config, db *store.Store, images *ImageStore) *Scanner {
	return &Scanner{
		cfg: cfg, db: db, images: images,
		status: model.ScanStatus{Phase: "idle", LastScan: map[string]int64{}, NeedsScan: map[string]bool{}},
	}
}

func (s *Scanner) Running() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.running
}

func (s *Scanner) Status(ctx context.Context) model.ScanStatus {
	s.mu.Lock()
	st := s.status
	s.mu.Unlock()
	st.LastScan = map[string]int64{}
	st.NeedsScan = map[string]bool{}
	for _, lib := range model.Libraries {
		st.LastScan[lib] = LastScanAt(ctx, s.db, lib)
		st.NeedsScan[lib] = NeedsScan(ctx, s.db, lib)
	}
	return st
}

func (s *Scanner) update(fn func(*model.ScanStatus)) {
	s.mu.Lock()
	fn(&s.status)
	s.mu.Unlock()
}

// Start launches a scan for one library ("movies" / "series" / "audiobooks")
// or "all". It returns false when another scan is already running.
func (s *Scanner) Start(library string) (bool, error) {
	if library == "" {
		library = "all"
	}
	if library != "all" && !model.ValidLibrary(library) {
		return false, errors.New("未知的资源库")
	}
	s.mu.Lock()
	if s.running {
		s.mu.Unlock()
		return false, nil
	}
	s.running = true
	s.status = model.ScanStatus{Running: true, Library: library, Phase: "walking", StartedAt: time.Now().Unix()}
	s.mu.Unlock()
	go s.run(library)
	return true, nil
}

func (s *Scanner) run(library string) {
	libs := model.Libraries
	if library != "all" {
		libs = []string{library}
	}
	hadError := false
	for _, lib := range libs {
		s.update(func(st *model.ScanStatus) {
			st.Library = lib
			st.Phase = "walking"
			st.Total, st.Done, st.Current = 0, 0, ""
		})
		if err := s.scanLibrary(context.Background(), lib); err != nil {
			hadError = true
			slog.Error("scan failed", "library", lib, "error", err)
			s.update(func(st *model.ScanStatus) { st.Phase = "error"; st.Current = err.Error() })
		}
		if err := MarkScanFinished(context.Background(), s.db, lib); err != nil {
			slog.Warn("mark scan finished failed", "library", lib, "error", err)
		}
	}
	s.mu.Lock()
	s.running = false
	s.status.Running = false
	s.status.Library = ""
	s.status.Current = ""
	s.status.FinishedAt = time.Now().Unix()
	if hadError {
		s.status.Phase = "error"
	} else {
		s.status.Phase = "done"
	}
	s.mu.Unlock()
}

type fileEntry struct {
	name  string
	abs   string
	size  int64
	mtime int64
}

type mediaFile struct {
	abs        string
	folderPath string
	fileName   string
	ext        string
	size       int64
	mtime      int64
	kind       string
}

type walkFolder struct {
	path       string
	parent     string
	name       string
	abs        string
	depth      int
	isPlaylist bool
	direct     []*mediaFile
	images     []fileEntry
	files      []fileEntry
	children   []string
	cover      string
	itemCount  int
	totalCount int
	durationMS int64
	sortIndex  int
}

func hashKey(prefix, identity string) string {
	sum := sha1.Sum([]byte(identity))
	return prefix + "_" + hex.EncodeToString(sum[:12]) + ".jpg"
}

func (s *Scanner) scanLibrary(ctx context.Context, library string) error {
	settings := LoadRootSettings(ctx, s.db, library, s.cfg.DefaultDir(library))
	if len(settings) == 0 {
		// Library disabled: clear its index.
		_, err := s.db.ApplyScan(ctx, store.ScanApply{Library: library})
		return err
	}
	roots := BuildRoots(settings, library)

	folders := map[string]*walkFolder{}
	var mediaFiles []*mediaFile
	for _, root := range roots.List() {
		st, err := os.Stat(root.Path)
		if err != nil || !st.IsDir() {
			slog.Warn("library root unavailable", "library", library, "path", root.Path)
			continue
		}
		s.walkDir(library, root, root.Path, "", folders, &mediaFiles)
	}

	// Sort direct media naturally and assign per-folder sort indexes.
	for _, f := range folders {
		sort.SliceStable(f.direct, func(i, j int) bool { return naturalLess(f.direct[i].fileName, f.direct[j].fileName) })
		sort.SliceStable(f.images, func(i, j int) bool { return naturalLess(f.images[i].name, f.images[j].name) })
	}
	// Children: natural sort and sibling index for the folder grid.
	for _, f := range folders {
		sort.SliceStable(f.children, func(i, j int) bool {
			return naturalLess(path.Base(f.children[i]), path.Base(f.children[j]))
		})
		for i, c := range f.children {
			if child := folders[c]; child != nil {
				child.sortIndex = i + 1
			}
		}
	}

	existing, err := s.db.ExistingMedia(ctx, library)
	if err != nil {
		return err
	}
	existingSubs, err := s.db.ScanSubtitles(ctx, library)
	if err != nil {
		return err
	}

	total := len(mediaFiles)
	s.update(func(st *model.ScanStatus) { st.Phase = "processing"; st.Total = total; st.Done = 0 })

	rows := make([]store.MediaRow, 0, total)
	rowIndex := make(map[*mediaFile]int, total)
	done := 0
	for _, f := range folders {
		for i, mf := range f.direct {
			done++
			if done%5 == 0 || done == total {
				s.update(func(st *model.ScanStatus) { st.Done = done; st.Current = mf.fileName })
			}
			ex, ok := existing[mf.abs]
			row := store.MediaRow{
				Library: library, FolderPath: mf.folderPath, FilePath: mf.abs, FileName: mf.fileName,
				Title: titleFromName(mf.fileName), Kind: mf.kind, Ext: strings.TrimPrefix(mf.ext, "."),
				Size: mf.size, Mtime: mf.mtime, SortIndex: i + 1,
			}
			if ok {
				row.ID = ex.ID
			}
			unchanged := ok && ex.Mtime == mf.mtime && ex.Size == mf.size
			if unchanged {
				row.DurationMS, row.Width, row.Height = ex.DurationMS, ex.Width, ex.Height
				row.VideoCodec, row.AudioCodec, row.Container = ex.VideoCodec, ex.AudioCodec, ex.Container
				row.PlayMode, row.Thumb, row.HDR = ex.PlayMode, ex.Thumb, ex.HDR
				subs := make([]store.SubtitleRow, 0, 4)
				for _, sr := range existingSubs[ex.ID] {
					if sr.Source == "embedded" {
						sr.MediaID = ex.ID
						subs = append(subs, sr)
					}
				}
				row.Subtitles = append(subs, externalSubtitles(mf, f)...)
			} else {
				probe, perr := ProbeMedia(ctx, s.cfg.FFprobePath, mf.abs)
				if perr != nil {
					slog.Warn("probe failed, skipping file", "file", mf.abs, "error", perr)
					continue
				}
				row.DurationMS, row.Width, row.Height = probe.DurationMS, probe.Width, probe.Height
				row.VideoCodec, row.AudioCodec, row.Container = probe.VideoCodec, probe.AudioCodec, probe.Container
				row.HDR = probe.HDR && mf.kind == "video"
				if mf.kind == "video" {
					row.PlayMode = VideoPlayMode(mf.ext, probe.VideoCodec, probe.AudioCodec)
					key := hashKey("v", fmt.Sprintf("%s|%s|%d|%d", library, mf.abs, mf.mtime, mf.size))
					if s.images.VideoThumb(ctx, key, mf.abs, probe.DurationMS) {
						row.Thumb = key
					}
				} else {
					row.PlayMode = AudioPlayMode(mf.ext, probe.AudioCodec)
				}
				subs := embeddedSubtitles(probe.Subtitles)
				row.Subtitles = append(subs, externalSubtitles(mf, f)...)
			}
			rowIndex[mf] = len(rows)
			rows = append(rows, row)
		}
	}

	// Per-folder direct counts / durations from successfully probed rows.
	directCount := map[string]int{}
	directDur := map[string]int64{}
	for _, f := range folders {
		for _, mf := range f.direct {
			idx, ok := rowIndex[mf]
			if !ok {
				continue
			}
			directCount[f.path]++
			directDur[f.path] += rows[idx].DurationMS
		}
		if library != model.LibraryMovies && directCount[f.path] > 0 {
			f.isPlaylist = true
		}
	}

	// Keep folders that are playlists, contain direct media, have kept
	// children, or are the library root.
	all := make([]*walkFolder, 0, len(folders))
	for _, f := range folders {
		all = append(all, f)
	}
	sort.SliceStable(all, func(i, j int) bool {
		if all[i].depth != all[j].depth {
			return all[i].depth > all[j].depth
		}
		return all[i].path < all[j].path
	})
	kept := map[string]bool{}
	for _, f := range all {
		hasChild := false
		for _, c := range f.children {
			if kept[c] {
				hasChild = true
				break
			}
		}
		if f.isPlaylist || directCount[f.path] > 0 || hasChild || f.path == "" {
			kept[f.path] = true
		}
	}

	// Totals (bottom-up).
	for _, f := range all {
		if !kept[f.path] {
			continue
		}
		totalCount := directCount[f.path]
		dur := directDur[f.path]
		for _, c := range f.children {
			if kept[c] {
				totalCount += folders[c].totalCount
				dur += folders[c].durationMS
			}
		}
		f.totalCount = totalCount
		f.durationMS = dur
		f.itemCount = directCount[f.path]
	}

	// Covers (bottom-up so parent folders can inherit a child's cover).
	for _, f := range all {
		if !kept[f.path] {
			continue
		}
		cover := ""
		if img, ok := chooseFolderImage(f.images); ok {
			key := hashKey("f", fmt.Sprintf("%s|%s|%s|%d|%d", library, f.path, img.name, img.mtime, img.size))
			if s.images.FolderCover(ctx, key, img.abs, library == model.LibraryAudiobooks) {
				cover = key
			}
		}
		// Audiobooks: album cover (embedded art) has priority over folder images.
		if library == model.LibraryAudiobooks && f.isPlaylist {
			embedded := ""
			for n, mf := range f.direct {
				if n >= 3 {
					break
				}
				if _, ok := rowIndex[mf]; !ok {
					continue
				}
				key := hashKey("a", fmt.Sprintf("%s|%s|%s|%d|%d", library, f.path, mf.fileName, mf.mtime, mf.size))
				if s.images.EmbeddedCover(ctx, key, mf.abs) {
					embedded = key
					break
				}
			}
			if embedded != "" {
				cover = embedded
			}
		}
		if cover == "" && library == model.LibrarySeries && f.isPlaylist {
			for _, mf := range f.direct {
				if idx, ok := rowIndex[mf]; ok && rows[idx].Thumb != "" {
					cover = rows[idx].Thumb
					break
				}
			}
		}
		if cover == "" {
			for _, mf := range f.direct {
				if idx, ok := rowIndex[mf]; ok && rows[idx].Thumb != "" {
					cover = rows[idx].Thumb
					break
				}
			}
		}
		if cover == "" {
			for _, c := range f.children {
				if kept[c] && folders[c].cover != "" {
					cover = folders[c].cover
					break
				}
			}
		}
		f.cover = cover
	}

	folderRows := make([]store.FolderRow, 0, len(all))
	for _, f := range all {
		if !kept[f.path] {
			continue
		}
		folderRows = append(folderRows, store.FolderRow{
			Library: library, Path: f.path, ParentPath: f.parent, Name: f.name, Cover: f.cover,
			IsPlaylist: f.isPlaylist, ItemCount: f.itemCount, TotalCount: f.totalCount,
			DurationMS: f.durationMS, SortIndex: f.sortIndex,
		})
	}

	res, err := s.db.ApplyScan(ctx, store.ScanApply{Library: library, Folders: folderRows, Media: rows})
	if err != nil {
		return err
	}
	slog.Info("scan finished", "library", library, "added", res.Added, "updated", res.Updated,
		"removed", res.Removed, "folders", res.Folders, "files", len(rows))

	if refs, err := s.db.AllImageRefs(ctx); err == nil {
		s.images.GC(refs, 10*time.Minute)
	}
	s.update(func(st *model.ScanStatus) { st.Done = total; st.Current = "" })
	return nil
}

func (s *Scanner) walkDir(library string, root Root, absDir, relDir string, folders map[string]*walkFolder, mediaFiles *[]*mediaFile) {
	vdir := root.Prefix
	if relDir != "" {
		if vdir == "" {
			vdir = relDir
		} else {
			vdir = vdir + "/" + relDir
		}
	}
	f := folders[vdir]
	if f == nil {
		name := vdir
		parent := ""
		depth := 0
		if vdir == "" {
			name = model.LibraryLabel(library)
		} else {
			name = path.Base(vdir)
			parent = path.Dir(vdir)
			if parent == "." {
				parent = ""
			}
			depth = strings.Count(vdir, "/") + 1
		}
		f = &walkFolder{path: vdir, parent: parent, name: name, abs: absDir, depth: depth}
		folders[vdir] = f
	}
	entries, err := os.ReadDir(absDir)
	if err != nil {
		slog.Warn("read dir failed", "dir", absDir, "error", err)
		return
	}
	var subdirs []string
	for _, e := range entries {
		name := e.Name()
		if isIgnoredName(name) {
			continue
		}
		if e.Type()&os.ModeSymlink != 0 {
			continue
		}
		full := filepath.Join(absDir, name)
		if e.IsDir() {
			subdirs = append(subdirs, name)
			continue
		}
		info, ierr := e.Info()
		if ierr != nil {
			continue
		}
		ext := strings.ToLower(filepath.Ext(name))
		fe := fileEntry{name: name, abs: full, size: info.Size(), mtime: info.ModTime().Unix()}
		f.files = append(f.files, fe)
		if IsImageExt(ext) {
			f.images = append(f.images, fe)
		}
		if IsMediaExt(library, ext) {
			kind := "video"
			if library == model.LibraryAudiobooks {
				kind = "audio"
			}
			mf := &mediaFile{abs: full, folderPath: vdir, fileName: name, ext: ext, size: fe.size, mtime: fe.mtime, kind: kind}
			f.direct = append(f.direct, mf)
			*mediaFiles = append(*mediaFiles, mf)
		}
	}
	for _, sub := range subdirs {
		childRel := sub
		if relDir != "" {
			childRel = relDir + "/" + sub
		}
		childVirtual := sub
		if vdir != "" {
			childVirtual = vdir + "/" + sub
		}
		f.children = append(f.children, childVirtual)
		s.walkDir(library, root, filepath.Join(absDir, sub), childRel, folders, mediaFiles)
	}
}

// chooseFolderImage prefers conventional cover file names, then any image.
func chooseFolderImage(images []fileEntry) (fileEntry, bool) {
	if len(images) == 0 {
		return fileEntry{}, false
	}
	priority := []string{"cover", "folder", "front", "album", "poster", "thumb", "fanart"}
	for _, want := range priority {
		for _, img := range images {
			base := strings.ToLower(strings.TrimSuffix(img.name, filepath.Ext(img.name)))
			if base == want {
				return img, true
			}
		}
	}
	return images[0], true
}

func embeddedSubtitles(streams []ProbeSubtitle) []store.SubtitleRow {
	out := make([]store.SubtitleRow, 0, len(streams))
	for _, ps := range streams {
		label := ps.Title
		if label == "" {
			label = languageLabel(ps.Lang)
		}
		if label == "" {
			label = fmt.Sprintf("内嵌字幕 %d", ps.Index+1)
		}
		out = append(out, store.SubtitleRow{
			Source: "embedded", Label: label, Lang: normalizeLang(ps.Lang),
			Format: ps.Codec, StreamIndex: ps.Index, FileName: "",
		})
	}
	return out
}

func externalSubtitles(mf *mediaFile, folder *walkFolder) []store.SubtitleRow {
	stem := strings.ToLower(strings.TrimSuffix(mf.fileName, filepath.Ext(mf.fileName)))
	out := make([]store.SubtitleRow, 0)
	for _, fe := range folder.files {
		ext := strings.ToLower(filepath.Ext(fe.name))
		if !IsSubExt(ext) {
			continue
		}
		base := strings.TrimSuffix(fe.name, filepath.Ext(fe.name))
		lb := strings.ToLower(base)
		langRaw := ""
		match := false
		if lb == stem {
			match = true
		} else if strings.HasPrefix(lb, stem+".") {
			match = true
			langRaw = strings.TrimPrefix(lb, stem+".")
		}
		if !match {
			continue
		}
		label := "外挂 · " + strings.ToUpper(strings.TrimPrefix(ext, "."))
		lang := ""
		if langRaw != "" {
			if ll := languageLabel(langRaw); ll != "" {
				label = "外挂 · " + ll
			} else {
				label = "外挂 · " + langRaw
			}
			lang = normalizeLang(langRaw)
		}
		out = append(out, store.SubtitleRow{
			Source: "external", Label: label, Lang: lang,
			Format: strings.TrimPrefix(ext, "."), StreamIndex: -1, FileName: fe.name,
		})
	}
	return out
}

func normalizeLang(raw string) string {
	l := strings.ToLower(strings.TrimSpace(raw))
	if i := strings.IndexAny(l, ".-_"); i > 0 {
		l = l[:i]
	}
	switch l {
	case "zh", "zho", "chi", "chs", "cht", "cn", "sc", "tc", "cmn", "chinese", "简体", "繁体", "中文":
		return "zh"
	case "en", "eng", "english", "英文", "英语":
		return "en"
	case "ja", "jpn", "jp", "japanese", "日文", "日语":
		return "ja"
	case "ko", "kor", "kr", "korean", "韩文", "韩语":
		return "ko"
	case "fr", "fre", "fra", "french":
		return "fr"
	case "de", "ger", "deu", "german":
		return "de"
	case "es", "spa", "spanish":
		return "es"
	case "ru", "rus", "russian":
		return "ru"
	}
	return ""
}

func languageLabel(raw string) string {
	switch normalizeLang(raw) {
	case "zh":
		return "中文"
	case "en":
		return "英语"
	case "ja":
		return "日语"
	case "ko":
		return "韩语"
	case "fr":
		return "法语"
	case "de":
		return "德语"
	case "es":
		return "西班牙语"
	case "ru":
		return "俄语"
	}
	return ""
}
