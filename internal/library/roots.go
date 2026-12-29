package library

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"

	"vega/internal/model"
	"vega/internal/store"
)

const (
	metaRootsPrefix        = "roots_"
	metaRootsUpdatedPrefix = "roots_updated_"
	metaLastScanPrefix     = "last_scan_"
	maxRootsPerLibrary     = 8
)

// Root is a resolved media directory inside a library namespace. With a single
// root the prefix is empty (its folders sit directly under the library root);
// with several roots every root becomes a top-level folder named after Prefix.
type Root struct {
	Path   string
	Name   string
	Prefix string
}

type Roots struct {
	list  []Root
	multi bool
}

func (r *Roots) Multi() bool  { return r.multi }
func (r *Roots) List() []Root { return r.list }
func (r *Roots) Len() int     { return len(r.list) }

// Resolve maps a virtual folder/file path to an absolute path below a root.
// The library root itself is "".
func (r *Roots) Resolve(virtual string) (abs string, root Root, ok bool) {
	v := strings.TrimPrefix(virtual, "/")
	if len(r.list) == 0 {
		return "", Root{}, false
	}
	if !r.multi {
		root = r.list[0]
		if v == "" {
			return root.Path, root, true
		}
		abs, err := safeJoin(root.Path, v)
		if err != nil {
			return "", root, false
		}
		return abs, root, true
	}
	if v == "" {
		return "", Root{}, false
	}
	prefix, rest, _ := strings.Cut(v, "/")
	for _, cand := range r.list {
		if cand.Prefix == prefix {
			if rest == "" {
				return cand.Path, cand, true
			}
			abs, err := safeJoin(cand.Path, rest)
			if err != nil {
				return "", cand, false
			}
			return abs, cand, true
		}
	}
	return "", Root{}, false
}

func safeJoin(root, rel string) (string, error) {
	clean := filepath.Clean(filepath.FromSlash(rel))
	if clean == ".." || strings.HasPrefix(clean, ".."+string(filepath.Separator)) || filepath.IsAbs(clean) {
		return "", errors.New("path escapes root")
	}
	return filepath.Join(root, clean), nil
}

func rootNameFor(rs model.RootSetting) string {
	if n := strings.TrimSpace(rs.Name); n != "" {
		return cleanText(strings.ReplaceAll(n, "/", "-"), 60)
	}
	base := filepath.Base(rs.Path)
	if base == "/" || base == "." || base == "" {
		return "媒体目录"
	}
	return cleanText(base, 60)
}

// BuildRoots turns settings into the runtime namespace for one library.
func BuildRoots(settings []model.RootSetting, library string) *Roots {
	if len(settings) == 0 {
		return &Roots{}
	}
	if len(settings) == 1 {
		return &Roots{list: []Root{{Path: filepath.Clean(settings[0].Path), Name: model.LibraryLabel(library), Prefix: ""}}}
	}
	used := map[string]bool{}
	list := make([]Root, 0, len(settings))
	for i, rs := range settings {
		base := rootNameFor(rs)
		if base == "" || base == "." || base == ".." || base == "/" {
			base = fmt.Sprintf("目录 %d", i+1)
		}
		name := base
		for n := 2; used[strings.ToLower(name)]; n++ {
			name = fmt.Sprintf("%s %d", base, n)
		}
		used[strings.ToLower(name)] = true
		list = append(list, Root{Path: filepath.Clean(rs.Path), Name: name, Prefix: name})
	}
	return &Roots{list: list, multi: true}
}

func rootsMetaKey(library string) string        { return metaRootsPrefix + library }
func rootsUpdatedKey(library string) string     { return metaRootsUpdatedPrefix + library }
func lastScanKey(library string) string         { return metaLastScanPrefix + library }

// LoadRootSettings returns the persisted roots for a library. A library with
// no saved setting falls back to its default directory; an explicitly saved
// empty list disables the library.
func LoadRootSettings(ctx context.Context, db *store.Store, library, defaultDir string) []model.RootSetting {
	raw, err := db.GetMeta(ctx, rootsMetaKey(library))
	if err != nil {
		return []model.RootSetting{{Path: filepath.Clean(defaultDir)}}
	}
	var saved []model.RootSetting
	if err := json.Unmarshal([]byte(raw), &saved); err != nil {
		var legacy []string
		if err2 := json.Unmarshal([]byte(raw), &legacy); err2 != nil {
			return []model.RootSetting{{Path: filepath.Clean(defaultDir)}}
		}
		for _, p := range legacy {
			saved = append(saved, model.RootSetting{Path: p})
		}
	}
	if len(saved) == 0 {
		return []model.RootSetting{}
	}
	cleaned, err := NormalizeRootSettings(saved, "")
	if err != nil {
		return []model.RootSetting{{Path: filepath.Clean(defaultDir)}}
	}
	return cleaned
}

// NormalizeRootSettings validates and cleans user supplied roots. An empty
// list is allowed and means the library is disabled.
func NormalizeRootSettings(in []model.RootSetting, dataDir string) ([]model.RootSetting, error) {
	if len(in) > maxRootsPerLibrary {
		return nil, fmt.Errorf("每个资源库最多配置 %d 个目录", maxRootsPerLibrary)
	}
	cleanData := ""
	if dataDir != "" {
		cleanData = filepath.Clean(dataDir)
	}
	out := make([]model.RootSetting, 0, len(in))
	seen := map[string]bool{}
	for _, rs := range in {
		p := strings.TrimSpace(rs.Path)
		if p == "" {
			continue
		}
		if strings.ContainsAny(p, "\x00\r\n") {
			return nil, errors.New("目录路径包含非法字符")
		}
		if !strings.HasPrefix(p, "/") {
			return nil, fmt.Errorf("资源库目录必须是容器内的绝对路径：%s", p)
		}
		p = filepath.Clean(p)
		if p == "/" || p == "." {
			return nil, errors.New("不能把整个根文件系统设为资源库目录")
		}
		if isReservedPath(p) {
			return nil, fmt.Errorf("这个目录是系统保留目录，不能作为资源库目录：%s", p)
		}
		if cleanData != "" && (p == cleanData || strings.HasPrefix(p, cleanData+"/")) {
			return nil, fmt.Errorf("不能把数据目录（固态盘）设为资源库目录：%s", p)
		}
		if seen[p] {
			continue
		}
		for _, prev := range out {
			if strings.HasPrefix(p, prev.Path+"/") || strings.HasPrefix(prev.Path, p+"/") {
				return nil, fmt.Errorf("资源库目录不能相互包含：%s 与 %s", prev.Path, p)
			}
		}
		seen[p] = true
		name := cleanText(strings.ReplaceAll(strings.TrimSpace(rs.Name), "/", "-"), 60)
		out = append(out, model.RootSetting{Path: p, Name: name})
	}
	return out, nil
}

// SaveRootSettings validates and persists one library's roots.
func SaveRootSettings(ctx context.Context, db *store.Store, library string, in []model.RootSetting, dataDir string) ([]model.RootSetting, error) {
	cleaned, err := NormalizeRootSettings(in, dataDir)
	if err != nil {
		return nil, err
	}
	raw, err := json.Marshal(cleaned)
	if err != nil {
		return nil, err
	}
	if err := db.SetMeta(ctx, rootsMetaKey(library), string(raw)); err != nil {
		return nil, err
	}
	if err := db.SetMeta(ctx, rootsUpdatedKey(library), strconv.FormatInt(time.Now().UnixNano(), 10)); err != nil {
		return nil, err
	}
	return cleaned, nil
}

// MarkScanFinished records the end of a scan for a library.
func MarkScanFinished(ctx context.Context, db *store.Store, library string) error {
	return db.SetMeta(ctx, lastScanKey(library), strconv.FormatInt(time.Now().UnixNano(), 10))
}

func LastScanAt(ctx context.Context, db *store.Store, library string) int64 {
	raw, err := db.GetMeta(ctx, lastScanKey(library))
	if err != nil {
		return 0
	}
	ns, _ := strconv.ParseInt(strings.TrimSpace(raw), 10, 64)
	if ns <= 0 {
		return 0
	}
	return ns / int64(time.Second)
}

func NeedsScan(ctx context.Context, db *store.Store, library string) bool {
	rawUpd, err := db.GetMeta(ctx, rootsUpdatedKey(library))
	if err != nil {
		return false
	}
	upd, _ := strconv.ParseInt(strings.TrimSpace(rawUpd), 10, 64)
	if upd <= 0 {
		return false
	}
	rawLast, err := db.GetMeta(ctx, lastScanKey(library))
	if err != nil {
		return true
	}
	last, _ := strconv.ParseInt(strings.TrimSpace(rawLast), 10, 64)
	return upd > last
}

func isReservedPath(p string) bool {
	for _, prefix := range []string{
		"/proc", "/sys", "/dev", "/etc", "/tmp", "/run", "/usr", "/bin", "/sbin",
		"/lib", "/lib32", "/lib64", "/var", "/boot", "/root", "/srv", "/opt",
	} {
		if p == prefix || strings.HasPrefix(p, prefix+"/") {
			return true
		}
	}
	// /media and /mnt are only mount parent directories and cannot be roots
	// themselves, but paths below them (e.g. /media/movies) are exactly where
	// NAS volumes are mounted, so they must stay allowed.
	return p == "/media" || p == "/mnt"
}

// MountedPaths parses /proc/mounts and returns mount points that could hold
// media (system mounts excluded). Reading /proc never touches a disk.
func MountedPaths() map[string]bool {
	out := map[string]bool{}
	f, err := os.Open("/proc/mounts")
	if err != nil {
		return out
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	sc.Buffer(make([]byte, 0, 64*1024), 1<<20)
	for sc.Scan() {
		fields := strings.Fields(sc.Text())
		if len(fields) < 3 {
			continue
		}
		mp := unescapeMount(fields[1])
		if !strings.HasPrefix(mp, "/") || mp == "/" || isReservedPath(mp) {
			continue
		}
		out[filepath.Clean(mp)] = true
	}
	return out
}

func unescapeMount(s string) string {
	if !strings.Contains(s, `\`) {
		return s
	}
	var b strings.Builder
	for i := 0; i < len(s); i++ {
		if s[i] == '\\' && i+3 < len(s) {
			if v, err := parseOctal(s[i+1 : i+4]); err == nil {
				b.WriteByte(byte(v))
				i += 3
				continue
			}
		}
		b.WriteByte(s[i])
	}
	return b.String()
}

func parseOctal(s string) (int, error) {
	v := 0
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '7' {
			return 0, errors.New("not octal")
		}
		v = v*8 + int(s[i]-'0')
	}
	return v, nil
}

// DetectCandidates lists directories that can be picked as a library root:
// mounted volumes, direct children of /media and /mnt, and the default dirs.
// Only stat() is used (never readdir on media disks) so this cannot wake a
// sleeping HDD. The SSD data directory and anything under it is excluded.
func DetectCandidates(defaultDirs []string, dataDir string, inUse map[string]bool) []model.RootCandidate {
	mounted := MountedPaths()
	cleanData := ""
	if dataDir != "" {
		cleanData = filepath.Clean(dataDir)
	}
	seen := map[string]bool{}
	out := make([]model.RootCandidate, 0, 10)
	add := func(p string) {
		p = filepath.Clean(p)
		if p == "/" || p == "." || isReservedPath(p) || seen[p] {
			return
		}
		if cleanData != "" && (p == cleanData || strings.HasPrefix(p, cleanData+"/")) {
			return
		}
		seen[p] = true
		c := model.RootCandidate{Path: p, Name: filepath.Base(p), Mounted: mounted[p], InUse: inUse[p]}
		if st, err := os.Stat(p); err == nil && st.IsDir() {
			c.Exists, c.IsDir = true, true
		}
		if !c.Exists && !c.Mounted {
			return
		}
		out = append(out, c)
	}
	mps := make([]string, 0, len(mounted))
	for mp := range mounted {
		mps = append(mps, mp)
	}
	sort.Strings(mps)
	for _, mp := range mps {
		add(mp)
	}
	for _, base := range []string{"/media", "/mnt"} {
		if entries, err := os.ReadDir(base); err == nil {
			for _, e := range entries {
				if e.IsDir() && !strings.HasPrefix(e.Name(), ".") {
					add(filepath.Join(base, e.Name()))
				}
			}
		}
	}
	for _, d := range defaultDirs {
		if d != "" {
			add(d)
		}
	}
	sort.SliceStable(out, func(i, j int) bool {
		if out[i].InUse != out[j].InUse {
			return out[i].InUse
		}
		return out[i].Path < out[j].Path
	})
	return out
}

// cleanText trims control characters and limits rune length.
func cleanText(s string, maxRunes int) string {
	s = strings.TrimSpace(s)
	var b strings.Builder
	n := 0
	for _, r := range s {
		if r < 0x20 || r == 0x7f {
			continue
		}
		if n >= maxRunes {
			break
		}
		b.WriteRune(r)
		n++
	}
	return strings.TrimSpace(b.String())
}
