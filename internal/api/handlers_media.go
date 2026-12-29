package api

import (
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"vega/internal/library"
	"vega/internal/model"
	"vega/internal/store"
)

var imageKeyRe = regexp.MustCompile(`^[a-z]_[0-9a-f]{24}\.jpg$`)

// ---------- home ----------

func (s *Server) handleHome(w http.ResponseWriter, r *http.Request, u model.User) {
	ctx := r.Context()
	// Fetch a generous window once, then split per library (max 12 each) so the
	// home page can show movies, series and audiobooks as separate modules.
	all, err := s.db.ContinueItems(ctx, u.ID, 60)
	if err != nil {
		slog.Error("continue items", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取继续播放列表")
		return
	}
	byLib := make(map[string][]model.ContinueItem, len(model.Libraries))
	for _, lib := range model.Libraries {
		byLib[lib] = make([]model.ContinueItem, 0, 4)
	}
	for _, it := range all {
		if len(byLib[it.Library]) < 12 {
			byLib[it.Library] = append(byLib[it.Library], it)
		}
	}
	cont := all
	if len(cont) > 12 {
		cont = cont[:12]
	}
	libs := make([]model.HomeLibrary, 0, len(model.Libraries))
	for _, lib := range model.Libraries {
		settings := library.LoadRootSettings(ctx, s.db, lib, s.cfg.DefaultDir(lib))
		enabled := len(settings) > 0
		sum, err := s.db.LibrarySummary(ctx, lib, enabled)
		if err != nil {
			slog.Error("library summary", "library", lib, "error", err)
			writeError(w, http.StatusInternalServerError, "无法读取资源库信息")
			return
		}
		libs = append(libs, model.HomeLibrary{
			Type: lib, Label: model.LibraryLabel(lib), Enabled: enabled,
			ItemCount: sum.ItemCount, PlaylistCount: sum.PlaylistCount, DurationMS: sum.DurationMS,
			LastScanAt: library.LastScanAt(ctx, s.db, lib), NeedsScan: library.NeedsScan(ctx, s.db, lib),
			Covers: sum.Covers,
		})
	}
	writeJSON(w, http.StatusOK, model.HomeResponse{
		Continue: cont, ContinueByLibrary: byLib, Libraries: libs, Scan: s.scanner.Status(ctx),
	})
}

func (s *Server) handleContinue(w http.ResponseWriter, r *http.Request, u model.User) {
	lib := r.URL.Query().Get("library")
	if lib != "" && !model.ValidLibrary(lib) {
		writeError(w, http.StatusBadRequest, "未知的资源库")
		return
	}
	items, err := s.db.ContinueItems(r.Context(), u.ID, 200)
	if err != nil {
		slog.Error("continue items", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取继续播放列表")
		return
	}
	if lib != "" {
		filtered := make([]model.ContinueItem, 0, len(items))
		for _, it := range items {
			if it.Library == lib {
				filtered = append(filtered, it)
			}
		}
		items = filtered
	}
	if len(items) > 30 {
		items = items[:30]
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": items})
}

// handleRoam returns a random movie or playlist from the user's libraries.
// GET /api/roam?library=all|movies|series|audiobooks&exclude=<previous key>
func (s *Server) handleRoam(w http.ResponseWriter, r *http.Request, u model.User) {
	lib := r.URL.Query().Get("library")
	if lib == "" {
		lib = "all"
	}
	if lib != "all" && !model.ValidLibrary(lib) {
		writeError(w, http.StatusBadRequest, "未知的资源库")
		return
	}
	exclude := strings.TrimSpace(r.URL.Query().Get("exclude"))
	item, total, err := s.db.RoamPick(r.Context(), u.ID, lib, exclude)
	if err != nil {
		slog.Error("roam pick", "library", lib, "error", err)
		writeError(w, http.StatusInternalServerError, "无法挑选推荐内容")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	writeJSON(w, http.StatusOK, model.RoamResponse{Item: item, Total: total})
}

// ---------- scan ----------

func (s *Server) handleScanStatus(w http.ResponseWriter, r *http.Request, _ model.User) {
	writeJSON(w, http.StatusOK, s.scanner.Status(r.Context()))
}

func (s *Server) handleStartScan(w http.ResponseWriter, r *http.Request, _ model.User) {
	var in struct {
		Library string `json:"library"`
	}
	if r.ContentLength != 0 {
		if err := decodeJSON(w, r, &in); err != nil {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
	}
	lib := strings.TrimSpace(in.Library)
	if lib == "" {
		lib = "all"
	}
	started, err := s.scanner.Start(lib)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if !started {
		writeError(w, http.StatusConflict, "已有扫描正在进行，请等待完成")
		return
	}
	writeJSON(w, http.StatusAccepted, s.scanner.Status(r.Context()))
}

// ---------- library settings ----------

func (s *Server) librarySettings(r *http.Request) (model.LibrariesResponse, error) {
	ctx := r.Context()
	resp := model.LibrariesResponse{Libraries: make([]model.LibrarySettings, 0, len(model.Libraries))}
	inUse := map[string]bool{}
	configured := map[string][]model.RootSetting{}
	for _, lib := range model.Libraries {
		settings := library.LoadRootSettings(ctx, s.db, lib, s.cfg.DefaultDir(lib))
		configured[lib] = settings
		for _, rs := range settings {
			inUse[filepath.Clean(rs.Path)] = true
		}
	}
	mounted := library.MountedPaths()
	for _, lib := range model.Libraries {
		settings := configured[lib]
		sum, err := s.db.LibrarySummary(ctx, lib, len(settings) > 0)
		if err != nil {
			return resp, err
		}
		ls := model.LibrarySettings{
			Type: lib, Label: model.LibraryLabel(lib), Description: model.LibraryDescription(lib),
			Roots: make([]model.LibraryRoot, 0, len(settings)), DefaultDir: s.cfg.DefaultDir(lib),
			NeedsScan: library.NeedsScan(ctx, s.db, lib), LastScanAt: library.LastScanAt(ctx, s.db, lib),
			ItemCount: sum.ItemCount, PlaylistCount: sum.PlaylistCount, DurationMS: sum.DurationMS,
		}
		for _, rs := range settings {
			p := filepath.Clean(rs.Path)
			name := strings.TrimSpace(rs.Name)
			if name == "" {
				name = filepath.Base(p)
			}
			lr := model.LibraryRoot{Path: p, Name: name, Mounted: mounted[p]}
			if st, err := os.Stat(p); err == nil && st.IsDir() {
				lr.Exists = true
			}
			lr.ItemCount, lr.PlaylistCount = s.db.RootStats(ctx, lib, p)
			ls.Roots = append(ls.Roots, lr)
		}
		resp.Libraries = append(resp.Libraries, ls)
	}
	resp.Candidates = library.DetectCandidates(
		[]string{s.cfg.MoviesDir, s.cfg.SeriesDir, s.cfg.AudiobooksDir}, s.cfg.DataDir, inUse)
	return resp, nil
}

func (s *Server) handleGetLibrarySettings(w http.ResponseWriter, r *http.Request, _ model.User) {
	resp, err := s.librarySettings(r)
	if err != nil {
		slog.Error("library settings", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取资源库设置")
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handlePutLibrarySettings(w http.ResponseWriter, r *http.Request, _ model.User) {
	var in struct {
		Type  string               `json:"type"`
		Roots []model.RootSetting  `json:"roots"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if !model.ValidLibrary(in.Type) {
		writeError(w, http.StatusBadRequest, "未知的资源库")
		return
	}
	if in.Roots == nil {
		in.Roots = []model.RootSetting{}
	}
	if _, err := library.SaveRootSettings(r.Context(), s.db, in.Type, in.Roots, s.cfg.DataDir); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	resp, err := s.librarySettings(r)
	if err != nil {
		slog.Error("library settings", "error", err)
		writeError(w, http.StatusInternalServerError, "已保存，但读取设置失败")
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

// ---------- cache settings ----------

func (s *Server) handleCacheStatus(w http.ResponseWriter, r *http.Request, _ model.User) {
	writeJSON(w, http.StatusOK, s.engine.CacheStatus(r.Context()))
}

func (s *Server) handlePutCacheSettings(w http.ResponseWriter, r *http.Request, _ model.User) {
	var in library.CacheSettings
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.engine.SetSettings(r.Context(), in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, s.engine.CacheStatus(r.Context()))
}

// ---------- browse / playlist ----------

func cleanFolderPath(raw string) string {
	p := strings.TrimSpace(raw)
	p = strings.ReplaceAll(p, "\\", "/")
	p = strings.Trim(p, "/")
	if p == "." {
		return ""
	}
	return p
}

func (s *Server) crumbs(r *http.Request, lib, p string) []model.Crumb {
	crumbs := []model.Crumb{{Name: model.LibraryLabel(lib), Path: ""}}
	if p == "" {
		return crumbs
	}
	acc := ""
	for i, seg := range strings.Split(p, "/") {
		if i == 0 {
			acc = seg
		} else {
			acc = acc + "/" + seg
		}
		name := seg
		if f, err := s.db.Folder(r.Context(), lib, acc); err == nil && f.Name != "" {
			name = f.Name
		}
		crumbs = append(crumbs, model.Crumb{Name: name, Path: acc})
	}
	return crumbs
}

func (s *Server) handleBrowse(w http.ResponseWriter, r *http.Request, u model.User) {
	ctx := r.Context()
	lib := r.URL.Query().Get("library")
	if !model.ValidLibrary(lib) {
		writeError(w, http.StatusBadRequest, "未知的资源库")
		return
	}
	p := cleanFolderPath(r.URL.Query().Get("path"))
	folder, err := s.db.Folder(ctx, lib, p)
	if err != nil {
		if !store.IsNotFound(err) {
			slog.Error("folder", "error", err)
			writeError(w, http.StatusInternalServerError, "无法读取文件夹")
			return
		}
		if p != "" {
			writeError(w, http.StatusNotFound, "文件夹不存在，可能已被移动或删除，请重新扫描")
			return
		}
		folder = model.FolderItem{Library: lib, Path: "", Name: model.LibraryLabel(lib)}
	}
	folders, err := s.db.ChildFolders(ctx, lib, p)
	if err != nil {
		slog.Error("child folders", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取子文件夹")
		return
	}
	s.db.AttachFolderProgress(ctx, u.ID, folders)
	items, err := s.db.MediaInFolder(ctx, lib, p, u.ID)
	if err != nil {
		slog.Error("media in folder", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取媒体列表")
		return
	}
	if folder.IsPlaylist {
		if prog, err := s.db.PlaylistProgressFor(ctx, u.ID, lib, p); err == nil {
			folder.Progress = prog
		}
	}
	writeJSON(w, http.StatusOK, model.BrowseResponse{
		Library: lib, Path: p, Folder: folder, Crumbs: s.crumbs(r, lib, p), Folders: folders, Items: items,
	})
}

func (s *Server) handlePlaylist(w http.ResponseWriter, r *http.Request, u model.User) {
	ctx := r.Context()
	lib := r.URL.Query().Get("library")
	if !model.ValidLibrary(lib) {
		writeError(w, http.StatusBadRequest, "未知的资源库")
		return
	}
	if lib == model.LibraryMovies {
		writeError(w, http.StatusBadRequest, "电影库不使用播放列表")
		return
	}
	p := cleanFolderPath(r.URL.Query().Get("path"))
	folder, err := s.db.Folder(ctx, lib, p)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "播放列表不存在，可能已被移动或删除，请重新扫描")
			return
		}
		slog.Error("playlist folder", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取播放列表")
		return
	}
	tracks, err := s.db.MediaInFolder(ctx, lib, p, u.ID)
	if err != nil {
		slog.Error("playlist tracks", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取播放列表")
		return
	}
	var total int64
	for _, t := range tracks {
		total += t.DurationMS
	}
	prog, err := s.db.PlaylistProgressFor(ctx, u.ID, lib, p)
	if err != nil {
		slog.Error("playlist progress", "error", err)
	}
	folder.Progress = prog
	writeJSON(w, http.StatusOK, model.PlaylistResponse{
		Library: lib, Path: p, Folder: folder, Crumbs: s.crumbs(r, lib, p), Tracks: tracks,
		DurationMS: total, Progress: prog,
	})
}

// ---------- media detail / images ----------

func (s *Server) handleMediaDetail(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	d, err := s.db.MediaByID(r.Context(), id, u.ID)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在，请重新扫描")
			return
		}
		slog.Error("media detail", "error", err)
		writeError(w, http.StatusInternalServerError, "无法读取媒体信息")
		return
	}
	writeJSON(w, http.StatusOK, d)
}

func serveImageFile(w http.ResponseWriter, r *http.Request, path string) {
	f, err := os.Open(path)
	if err != nil {
		writeError(w, http.StatusNotFound, "图片不存在")
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || st.IsDir() {
		writeError(w, http.StatusNotFound, "图片不存在")
		return
	}
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", "private, max-age=86400, immutable")
	http.ServeContent(w, r, "", st.ModTime(), f)
}

func (s *Server) handleMediaThumb(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	d, err := s.db.MediaByID(r.Context(), id, u.ID)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取媒体信息")
		return
	}
	if d.Thumb == "" {
		writeError(w, http.StatusNotFound, "暂无缩略图")
		return
	}
	serveImageFile(w, r, s.images.Path(d.Thumb))
}

func (s *Server) handleImage(w http.ResponseWriter, r *http.Request, _ model.User) {
	key := r.PathValue("key")
	if !imageKeyRe.MatchString(key) {
		writeError(w, http.StatusNotFound, "图片不存在")
		return
	}
	serveImageFile(w, r, s.images.Path(key))
}

// ---------- streaming / prepare ----------

var streamTypes = map[string]string{
	"mp4": "video/mp4", "m4v": "video/mp4", "mov": "video/quicktime", "webm": "video/webm",
	"mkv": "video/x-matroska", "avi": "video/x-msvideo", "ts": "video/mp2t", "flv": "video/x-flv",
	"wmv": "video/x-ms-wmv", "mpg": "video/mpeg", "mpeg": "video/mpeg", "3gp": "video/3gpp",
	"mp3": "audio/mpeg", "flac": "audio/flac", "m4a": "audio/mp4", "m4b": "audio/mp4",
	"aac": "audio/aac", "wav": "audio/wav", "ogg": "audio/ogg", "opus": "audio/ogg",
	"wma": "audio/x-ms-wma", "ape": "audio/x-ape", "aiff": "audio/aiff", "aif": "audio/aiff",
	"mka": "audio/x-matroska", "mpc": "audio/x-musepack", "dsf": "audio/x-dsf", "dff": "audio/x-dff",
}

func (s *Server) handleStream(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	ctx := r.Context()
	mf, err := s.db.MediaFile(ctx, id)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在，请重新扫描")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取媒体信息")
		return
	}
	plan, err := s.engine.StreamPlan(ctx, mf, r.URL.Query().Get("mode"), r.URL.Query().Get("h"))
	if err != nil {
		if errors.Is(err, library.ErrInvalidPlan) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		writeError(w, http.StatusInternalServerError, "无法解析播放方式")
		return
	}
	path, ready := s.engine.ResolveStream(ctx, mf, plan)
	if !ready {
		writeError(w, http.StatusConflict, "播放流尚未准备好")
		return
	}
	f, err := os.Open(path)
	if err != nil {
		writeError(w, http.StatusNotFound, "媒体文件不存在，或所在磁盘未挂载")
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || st.IsDir() {
		writeError(w, http.StatusNotFound, "媒体文件不存在，或所在磁盘未挂载")
		return
	}
	ext := strings.ToLower(strings.TrimPrefix(filepath.Ext(path), "."))
	if ct := streamTypes[ext]; ct != "" {
		w.Header().Set("Content-Type", ct)
	}
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Accept-Ranges", "bytes")
	http.ServeContent(w, r, "", st.ModTime(), f)
}

// decodePlayRequest reads an optional {mode, height} override body. An empty
// body means "follow the server playback setting".
func decodePlayRequest(w http.ResponseWriter, r *http.Request) (library.PlayRequest, error) {
	var req library.PlayRequest
	if r.Body == nil {
		return req, nil
	}
	r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil && !errors.Is(err, io.EOF) {
		return req, errors.New("请求内容格式不正确")
	}
	return req, nil
}

// queryPlayRequest reads ?mode=&h= overrides from a GET prepare/status call.
func queryPlayRequest(r *http.Request) library.PlayRequest {
	q := r.URL.Query()
	return library.PlayRequest{Mode: q.Get("mode"), Height: q.Get("h")}
}

func (s *Server) handlePrepare(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	req, err := decodePlayRequest(w, r)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	info, err := s.engine.Prepare(r.Context(), id, req)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在，请重新扫描")
			return
		}
		if errors.Is(err, library.ErrInvalidPlan) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		slog.Warn("prepare failed", "media", id, "error", err)
		writeError(w, http.StatusServiceUnavailable, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, info)
}

func (s *Server) handlePrepareStatus(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	info, err := s.engine.PrepareStatus(r.Context(), id, queryPlayRequest(r))
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在，请重新扫描")
			return
		}
		if errors.Is(err, library.ErrInvalidPlan) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取准备状态")
		return
	}
	writeJSON(w, http.StatusOK, info)
}

func (s *Server) handleCancelPrepare(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	s.engine.CancelPrepare(id)
	w.WriteHeader(http.StatusNoContent)
}

// ---------- progress ----------

func (s *Server) handleSaveProgress(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	var in struct {
		PositionMS int64 `json:"position_ms"`
		DurationMS int64 `json:"duration_ms"`
		Completed  bool  `json:"completed"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	ctx := r.Context()
	d, err := s.db.MediaByID(ctx, id, u.ID)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在，请重新扫描")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法保存进度")
		return
	}
	pos, dur := in.PositionMS, in.DurationMS
	if pos < 0 {
		pos = 0
	}
	if dur <= 0 {
		dur = d.DurationMS
	}
	if dur > 0 && pos > dur {
		pos = dur
	}
	if err := s.db.SaveProgress(ctx, u.ID, id, pos, dur, in.Completed, d.Library, d.FolderPath); err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在，请重新扫描")
			return
		}
		slog.Error("save progress", "media", id, "user", u.ID, "error", err)
		writeError(w, http.StatusInternalServerError, "保存进度失败")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// ---------- subtitles ----------

func (s *Server) handleSubtitleVTT(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	sid, ok := parseID(r, "sid")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的字幕")
		return
	}
	data, err := s.subs.VTT(r.Context(), id, sid)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "字幕不存在")
			return
		}
		writeError(w, http.StatusUnprocessableEntity, err.Error())
		return
	}
	w.Header().Set("Content-Type", "text/vtt; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}

func (s *Server) handleSubtitleUpload(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	d, err := s.db.MediaByID(r.Context(), id, u.ID)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "媒体不存在，请重新扫描")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取媒体信息")
		return
	}
	if d.Kind != "video" {
		writeError(w, http.StatusBadRequest, "只有视频支持上传字幕")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, 8<<20)
	if err := r.ParseMultipartForm(6 << 20); err != nil {
		var mbe *http.MaxBytesError
		if errors.As(err, &mbe) {
			writeError(w, http.StatusRequestEntityTooLarge, "字幕文件不能超过 5 MB")
			return
		}
		writeError(w, http.StatusBadRequest, "上传内容格式不正确")
		return
	}
	if r.MultipartForm != nil {
		defer r.MultipartForm.RemoveAll()
	}
	file, hdr, err := r.FormFile("file")
	if err != nil {
		writeError(w, http.StatusBadRequest, "请选择字幕文件")
		return
	}
	defer file.Close()
	data, err := io.ReadAll(io.LimitReader(file, 5<<20+1))
	if err != nil {
		writeError(w, http.StatusBadRequest, "读取字幕文件失败")
		return
	}
	sub, err := s.subs.Upload(r.Context(), id, hdr.Filename, data)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"subtitle": sub})
}

func (s *Server) handleSubtitleDelete(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的媒体")
		return
	}
	sid, ok := parseID(r, "sid")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的字幕")
		return
	}
	if err := s.subs.Delete(r.Context(), id, sid); err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "字幕不存在")
			return
		}
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
