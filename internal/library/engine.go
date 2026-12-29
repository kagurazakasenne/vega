package library

import (
	"bufio"
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"vega/internal/config"
	"vega/internal/model"
	"vega/internal/store"
)

const (
	metaHotEnabled       = "hot_enabled"
	metaHotLimitMB       = "hot_cache_mb"
	metaTransLimitMB     = "transcode_cache_mb"
	metaHWAccel          = "hw_accel"
	metaHWDevice         = "hw_device"
	metaPlayPolicy       = "play_policy"
	metaTransHeight      = "transcode_height"
	minHotLimitMB        = 64
	maxHotLimitMB        = 64 * 1024
	minTransLimitMB      = 512
	maxTransLimitMB      = 256 * 1024
)

// Playback policies and transcode heights accepted by the settings API and
// by per-request prepare overrides.
var (
	playPolicies = map[string]bool{"auto": true, "direct": true, "remux": true, "transcode": true}
	transHeights = map[string]bool{"auto": true, "source": true, "1080": true, "720": true, "480": true, "360": true}
)

// PlayPlan is how one media file is delivered to a client.
type PlayPlan struct {
	Mode   string // direct | remux | transcode (effective mode, never "auto")
	Height string // video transcode target: auto (smart, 1080 cap) | source | 1080 | 720 | 480 | 360
}

// PlayRequest optionally overrides the server's playback setting for a single
// playback session. Empty values (or "auto") mean "follow the server setting".
type PlayRequest struct {
	Mode   string `json:"mode,omitempty"`
	Height string `json:"height,omitempty"`
}

// Job is one on-demand remux/transcode task. Jobs live in memory: a restart
// simply forgets them and the browser asks again when needed. Jobs are keyed
// by media + plan so switching quality never cancels or mixes up another
// variant's output.
type Job struct {
	Key      string
	MediaID  int64
	Mode     string
	Height   string // auto | source | 1080 | 720 | 480 | 360 (video transcode only)
	Status   string // queued | running | ready | error
	Progress float64
	Speed    string
	ETA      int64
	Message  string
	HW       bool
	cancel   context.CancelFunc
}

func (j *Job) info() model.PlayInfo {
	return model.PlayInfo{
		MediaID: j.MediaID, Mode: j.Mode, Height: j.Height, Status: j.Status, Progress: j.Progress,
		Speed: j.Speed, ETASeconds: j.ETA, Message: j.Message, HW: j.HW,
		StreamURL: streamURL(j.MediaID, PlayPlan{Mode: j.Mode, Height: j.Height}),
	}
}

type CacheSettings struct {
	HotEnabled       bool   `json:"hot_enabled"`
	HotLimitMB       int64  `json:"hot_limit_mb"`
	TranscodeLimitMB int64  `json:"transcode_limit_mb"`
	HWAccel          bool   `json:"hw_accel"`
	HWDevice         string `json:"hw_device"` // auto | off | <gpu id>
	PlayPolicy       string `json:"play_policy"`      // auto | direct | remux | transcode
	TranscodeHeight  string `json:"transcode_height"` // auto | source | 1080 | 720 | 480 | 360
}

// Engine prepares playable streams: direct files are served as-is (audio
// originals are copied to the SSD hot cache on first play), everything else
// is remuxed/transcoded once into the SSD transcode cache.
type Engine struct {
	cfg          config.Config
	db           *store.Store
	ffmpeg       string
	transcodeDir string
	hotDir       string
	defaultHotMB int64
	defaultTrMB  int64
	gpus         []model.GPUInfo

	mu    sync.Mutex
	jobs  map[string]*Job
	queue chan string

	hotMu      sync.Mutex
	hotPending map[int64]bool
	hotQueue   chan int64
}

func NewEngine(cfg config.Config, db *store.Store) (*Engine, error) {
	transcodeDir := filepath.Join(cfg.DataDir, "transcodes")
	hotDir := filepath.Join(cfg.DataDir, "hotcache")
	if err := os.MkdirAll(transcodeDir, 0o750); err != nil {
		return nil, err
	}
	if err := os.MkdirAll(hotDir, 0o750); err != nil {
		return nil, err
	}
	e := &Engine{
		cfg: cfg, db: db, ffmpeg: cfg.FFmpegPath, transcodeDir: transcodeDir, hotDir: hotDir,
		defaultHotMB: cfg.HotCacheMB, defaultTrMB: cfg.TranscodeCacheMB,
		jobs: map[string]*Job{}, queue: make(chan string, 64),
		hotPending: map[int64]bool{}, hotQueue: make(chan int64, 32),
	}
	e.gpus = detectGPUs(cfg.FFmpegPath, cfg.HWAccel)
	go e.transcodeWorker()
	go e.hotWorker()
	e.cleanupParts()
	return e, nil
}

func (e *Engine) cleanupParts() {
	for _, dir := range []string{e.transcodeDir, e.hotDir} {
		entries, err := os.ReadDir(dir)
		if err != nil {
			continue
		}
		for _, en := range entries {
			if strings.Contains(en.Name(), ".part") {
				_ = os.Remove(filepath.Join(dir, en.Name()))
			}
		}
	}
}

// HWAvailable reports whether at least one usable hardware transcoding device
// was found at startup.
func (e *Engine) HWAvailable() bool {
	for _, g := range e.gpus {
		if g.Available {
			return true
		}
	}
	return false
}

// GPUs returns the detected hardware transcoding devices.
func (e *Engine) GPUs() []model.GPUInfo { return e.gpus }

// hwChoice returns the raw user choice: "auto", "off" or a concrete GPU id.
// The legacy boolean meta key is honoured for installations that saved it.
func (e *Engine) hwChoice(ctx context.Context) string {
	if raw, err := e.db.GetMeta(ctx, metaHWDevice); err == nil {
		v := strings.TrimSpace(raw)
		if v != "" {
			return v
		}
	}
	if !e.metaBool(ctx, metaHWAccel, true) {
		return "off"
	}
	return "auto"
}

// pickGPU resolves a choice to a usable device. ok=false means software
// transcoding should be used.
func (e *Engine) pickGPU(choice string) (model.GPUInfo, bool) {
	if choice == "" || choice == "off" {
		return model.GPUInfo{}, false
	}
	if choice == "auto" {
		for _, g := range e.gpus {
			if g.Available {
				return g, true
			}
		}
		return model.GPUInfo{}, false
	}
	for _, g := range e.gpus {
		if g.ID == choice && g.Available {
			return g, true
		}
	}
	return model.GPUInfo{}, false
}

// resolveHW returns the GPU to use for the next transcode job.
func (e *Engine) resolveHW(ctx context.Context) (model.GPUInfo, bool) {
	return e.pickGPU(e.hwChoice(ctx))
}

// ---------- settings ----------

func (e *Engine) metaBool(ctx context.Context, key string, fallback bool) bool {
	raw, err := e.db.GetMeta(ctx, key)
	if err != nil {
		return fallback
	}
	return raw == "1" || raw == "true"
}

func (e *Engine) metaInt(ctx context.Context, key string, fallback int64) int64 {
	raw, err := e.db.GetMeta(ctx, key)
	if err != nil {
		return fallback
	}
	v, err := strconv.ParseInt(strings.TrimSpace(raw), 10, 64)
	if err != nil || v <= 0 {
		return fallback
	}
	return v
}

func (e *Engine) metaStr(ctx context.Context, key, fallback string) string {
	raw, err := e.db.GetMeta(ctx, key)
	if err != nil {
		return fallback
	}
	if v := strings.TrimSpace(raw); v != "" {
		return v
	}
	return fallback
}

func (e *Engine) Settings(ctx context.Context) CacheSettings {
	choice := e.hwChoice(ctx)
	_, enabled := e.pickGPU(choice)
	policy := e.metaStr(ctx, metaPlayPolicy, "auto")
	if !playPolicies[policy] {
		policy = "auto"
	}
	height := e.metaStr(ctx, metaTransHeight, "auto")
	if !transHeights[height] {
		height = "auto"
	}
	return CacheSettings{
		HotEnabled:       e.metaBool(ctx, metaHotEnabled, e.defaultHotMB > 0),
		HotLimitMB:       e.metaInt(ctx, metaHotLimitMB, e.defaultHotMB),
		TranscodeLimitMB: e.metaInt(ctx, metaTransLimitMB, e.defaultTrMB),
		HWAccel:          enabled,
		HWDevice:         choice,
		PlayPolicy:       policy,
		TranscodeHeight:  height,
	}
}

func (e *Engine) SetSettings(ctx context.Context, in CacheSettings) error {
	if in.HotLimitMB < minHotLimitMB || in.HotLimitMB > maxHotLimitMB {
		return fmt.Errorf("热缓存容量需在 %d MB 到 %d MB 之间", minHotLimitMB, maxHotLimitMB)
	}
	if in.TranscodeLimitMB < minTransLimitMB || in.TranscodeLimitMB > maxTransLimitMB {
		return fmt.Errorf("转码缓存容量需在 %d MB 到 %d MB 之间", minTransLimitMB, maxTransLimitMB)
	}
	choice := strings.TrimSpace(in.HWDevice)
	if choice == "" {
		if in.HWAccel {
			choice = "auto"
		} else {
			choice = "off"
		}
	}
	switch choice {
	case "auto", "off":
	default:
		found := false
		for _, g := range e.gpus {
			if g.ID != choice {
				continue
			}
			found = true
			if !g.Available {
				reason := g.Reason
				if reason == "" {
					reason = "设备不可用"
				}
				return fmt.Errorf("所选显卡不可用：%s", reason)
			}
		}
		if !found {
			return errors.New("未检测到所选的显卡设备，请刷新后重试")
		}
	}
	// Playback policy / height: an omitted field keeps the stored value so
	// older clients that only send the cache fields do not reset them.
	current := e.Settings(ctx)
	policy := strings.ToLower(strings.TrimSpace(in.PlayPolicy))
	if policy == "" {
		policy = current.PlayPolicy
	}
	if !playPolicies[policy] {
		return errors.New("不支持的播放方式")
	}
	height := strings.ToLower(strings.TrimSpace(in.TranscodeHeight))
	if height == "" {
		height = current.TranscodeHeight
	}
	if !transHeights[height] {
		return errors.New("不支持的转码分辨率")
	}
	flag := func(b bool) string {
		if b {
			return "1"
		}
		return "0"
	}
	if err := e.db.SetMeta(ctx, metaHotEnabled, flag(in.HotEnabled)); err != nil {
		return err
	}
	if err := e.db.SetMeta(ctx, metaPlayPolicy, policy); err != nil {
		return err
	}
	if err := e.db.SetMeta(ctx, metaTransHeight, height); err != nil {
		return err
	}
	if err := e.db.SetMeta(ctx, metaHotLimitMB, strconv.FormatInt(in.HotLimitMB, 10)); err != nil {
		return err
	}
	if err := e.db.SetMeta(ctx, metaTransLimitMB, strconv.FormatInt(in.TranscodeLimitMB, 10)); err != nil {
		return err
	}
	if err := e.db.SetMeta(ctx, metaHWDevice, choice); err != nil {
		return err
	}
	if err := e.db.SetMeta(ctx, metaHWAccel, flag(choice != "off")); err != nil {
		return err
	}
	if !in.HotEnabled {
		e.clearDir(e.hotDir)
	} else {
		e.evictDir(e.hotDir, in.HotLimitMB*1024*1024)
	}
	e.evictDir(e.transcodeDir, in.TranscodeLimitMB*1024*1024)
	return nil
}

// CacheStatus reports SSD cache usage, hardware transcoding devices and
// active prepare jobs.
func (e *Engine) CacheStatus(ctx context.Context) model.CacheStatus {
	st := e.Settings(ctx)
	hotUsed, hotFiles := dirUsage(e.hotDir)
	trUsed, trFiles := dirUsage(e.transcodeDir)
	e.mu.Lock()
	jobs := make([]model.PlayInfo, 0, len(e.jobs))
	for _, j := range e.jobs {
		jobs = append(jobs, j.info())
	}
	e.mu.Unlock()
	sort.Slice(jobs, func(i, j int) bool { return jobs[i].MediaID < jobs[j].MediaID })
	if len(jobs) > 12 {
		jobs = jobs[:12]
	}
	active, enabled := e.pickGPU(st.HWDevice)
	gpus := e.gpus
	if gpus == nil {
		gpus = []model.GPUInfo{}
	}
	return model.CacheStatus{
		HotEnabled: st.HotEnabled, HotLimitBytes: st.HotLimitMB * 1024 * 1024, HotUsedBytes: hotUsed, HotFiles: hotFiles,
		TranscodeLimitBytes: st.TranscodeLimitMB * 1024 * 1024, TranscodeUsedBytes: trUsed, TranscodeFiles: trFiles,
		HWAccel: enabled, HWAvailable: e.HWAvailable(), HWDevice: active.ID, HWBackend: active.Backend,
		HWChoice: st.HWDevice, PlayPolicy: st.PlayPolicy, TranscodeHeight: st.TranscodeHeight,
		GPUs: gpus, Jobs: jobs,
	}
}

// ---------- playback plans ----------

// ErrInvalidPlan is returned when a requested playback mode or transcode
// height is not supported.
var ErrInvalidPlan = errors.New("播放参数无效")

func invalidPlan(format string, args ...any) error {
	return fmt.Errorf("%w：%s", ErrInvalidPlan, fmt.Sprintf(format, args...))
}

func normalizePlan(mf store.MediaFile, p PlayPlan) PlayPlan {
	if p.Mode != "transcode" || mf.Kind == "audio" || p.Height == "" {
		p.Height = "auto"
	}
	return p
}

// planHeight is the height reported in API responses: only video transcodes
// carry one.
func planHeight(mf store.MediaFile, p PlayPlan) string {
	p = normalizePlan(mf, p)
	if p.Mode != "transcode" || mf.Kind == "audio" {
		return ""
	}
	return p.Height
}

func streamURL(mediaID int64, p PlayPlan) string {
	q := url.Values{}
	q.Set("mode", p.Mode)
	if p.Mode == "transcode" {
		h := p.Height
		if h == "" {
			h = "auto"
		}
		q.Set("h", h)
	}
	return fmt.Sprintf("/api/media/%d/stream?%s", mediaID, q.Encode())
}

// effectivePlan maps a playback policy onto one file. "auto" is the smart
// decision stored at scan time (direct / remux / transcode).
func effectivePlan(mf store.MediaFile, policy, height string) PlayPlan {
	mode := mf.PlayMode
	switch policy {
	case "direct":
		mode = "direct"
	case "remux":
		if mf.Kind != "audio" {
			mode = "remux"
		}
	case "transcode":
		mode = "transcode"
	}
	return normalizePlan(mf, PlayPlan{Mode: mode, Height: height})
}

// resolvePlan merges the server playback setting with an optional per-request
// override.
func (e *Engine) resolvePlan(ctx context.Context, mf store.MediaFile, req PlayRequest) (PlayPlan, error) {
	st := e.Settings(ctx)
	policy, height := st.PlayPolicy, st.TranscodeHeight
	mode := strings.ToLower(strings.TrimSpace(req.Mode))
	if mode != "" && mode != "auto" && mode != "server" {
		if !playPolicies[mode] {
			return PlayPlan{}, invalidPlan("不支持的播放方式：%s", req.Mode)
		}
		policy = mode
	}
	h := strings.ToLower(strings.TrimSpace(req.Height))
	if h != "" && h != "auto" {
		if !transHeights[h] {
			return PlayPlan{}, invalidPlan("不支持的转码分辨率：%s", req.Height)
		}
		height = h
	}
	return effectivePlan(mf, policy, height), nil
}

// StreamPlan resolves the plan encoded in a stream URL. An empty mode keeps
// backwards compatibility: it follows the server's current playback setting.
func (e *Engine) StreamPlan(ctx context.Context, mf store.MediaFile, mode, height string) (PlayPlan, error) {
	m := strings.ToLower(strings.TrimSpace(mode))
	if m == "" || m == "auto" {
		return e.resolvePlan(ctx, mf, PlayRequest{})
	}
	if !playPolicies[m] {
		return PlayPlan{}, invalidPlan("不支持的播放方式：%s", mode)
	}
	if mf.Kind == "audio" && m == "remux" {
		m = mf.PlayMode
	}
	if m != "transcode" {
		return normalizePlan(mf, PlayPlan{Mode: m}), nil
	}
	h := strings.ToLower(strings.TrimSpace(height))
	if h == "" {
		h = "auto"
	}
	if !transHeights[h] {
		return PlayPlan{}, invalidPlan("不支持的转码分辨率：%s", height)
	}
	return normalizePlan(mf, PlayPlan{Mode: m, Height: h}), nil
}

func jobKey(mediaID int64, plan PlayPlan) string {
	if plan.Height == "" || plan.Height == "auto" {
		return fmt.Sprintf("%d:%s", mediaID, plan.Mode)
	}
	return fmt.Sprintf("%d:%s:%s", mediaID, plan.Mode, plan.Height)
}

// ---------- paths ----------

func (e *Engine) outputPath(mf store.MediaFile, plan PlayPlan) string {
	plan = normalizePlan(mf, plan)
	ext := ".mp4"
	if mf.Kind == "audio" {
		ext = ".mp3"
	}
	// Keep the legacy file name for the smart default plan so existing
	// transcode/remux caches stay valid across upgrades.
	key := plan.Mode
	if plan.Mode != mf.PlayMode || plan.Height != "auto" {
		key = plan.Mode + "-" + plan.Height
	}
	return filepath.Join(e.transcodeDir, fmt.Sprintf("%d-%d-%d-%s%s", mf.ID, mf.Mtime, mf.Size, key, ext))
}

func (e *Engine) partPath(out string) string {
	ext := filepath.Ext(out)
	return strings.TrimSuffix(out, ext) + ".part" + ext
}

func (e *Engine) hotPath(mf store.MediaFile) string {
	ext := strings.ToLower(strings.TrimPrefix(mf.Ext, "."))
	if ext == "" || len(ext) > 8 {
		ext = "bin"
	}
	return filepath.Join(e.hotDir, fmt.Sprintf("%d-%d-%d.%s", mf.ID, mf.Mtime, mf.Size, ext))
}

func (e *Engine) fileReady(path string) bool {
	st, err := os.Stat(path)
	if err != nil || st.Size() <= 0 {
		return false
	}
	now := time.Now()
	_ = os.Chtimes(path, now, now)
	return true
}

// ResolveStream returns the file that should be served for a media item.
// ok=false means the media needs preparation first.
func (e *Engine) ResolveStream(ctx context.Context, mf store.MediaFile, plan PlayPlan) (string, bool) {
	plan = normalizePlan(mf, plan)
	if plan.Mode == "direct" {
		if mf.Kind == "audio" {
			if e.metaBool(ctx, metaHotEnabled, e.defaultHotMB > 0) {
				hp := e.hotPath(mf)
				if e.fileReady(hp) {
					return hp, true
				}
			}
			e.enqueueHot(mf)
		}
		return mf.FilePath, true
	}
	out := e.outputPath(mf, plan)
	if e.fileReady(out) {
		return out, true
	}
	return "", false
}

// ---------- prepare / jobs ----------

func (e *Engine) idleInfo(mf store.MediaFile, plan PlayPlan) model.PlayInfo {
	return model.PlayInfo{
		MediaID: mf.ID, Mode: plan.Mode, Height: planHeight(mf, plan), Status: "idle", Progress: 0,
		StreamURL: streamURL(mf.ID, plan),
	}
}

// Prepare returns the current play info and starts a remux/transcode job when
// one is needed and not already running or cached. req may override the
// server's playback policy for this playback session.
func (e *Engine) Prepare(ctx context.Context, mediaID int64, req PlayRequest) (model.PlayInfo, error) {
	mf, err := e.db.MediaFile(ctx, mediaID)
	if err != nil {
		return model.PlayInfo{}, err
	}
	plan, err := e.resolvePlan(ctx, mf, req)
	if err != nil {
		return model.PlayInfo{}, err
	}
	url := streamURL(mf.ID, plan)
	if plan.Mode == "direct" {
		return model.PlayInfo{MediaID: mf.ID, Mode: "direct", Status: "ready", Progress: 100, StreamURL: url}, nil
	}
	if e.fileReady(e.outputPath(mf, plan)) {
		return model.PlayInfo{MediaID: mf.ID, Mode: plan.Mode, Height: planHeight(mf, plan), Status: "ready", Progress: 100, StreamURL: url}, nil
	}
	key := jobKey(mf.ID, plan)
	e.mu.Lock()
	if j, ok := e.jobs[key]; ok && j.Status != "error" {
		info := j.info()
		e.mu.Unlock()
		return info, nil
	}
	j := &Job{Key: key, MediaID: mf.ID, Mode: plan.Mode, Height: planHeight(mf, plan), Status: "queued",
		HW: e.Settings(ctx).HWAccel && plan.Mode == "transcode"}
	e.jobs[key] = j
	info := j.info()
	e.mu.Unlock()

	select {
	case e.queue <- key:
	default:
		e.mu.Lock()
		delete(e.jobs, key)
		e.mu.Unlock()
		return model.PlayInfo{}, errors.New("转码队列已满，请稍后再试")
	}
	return info, nil
}

// PrepareStatus returns the state of a prepare job without starting one.
func (e *Engine) PrepareStatus(ctx context.Context, mediaID int64, req PlayRequest) (model.PlayInfo, error) {
	mf, err := e.db.MediaFile(ctx, mediaID)
	if err != nil {
		return model.PlayInfo{}, err
	}
	plan, err := e.resolvePlan(ctx, mf, req)
	if err != nil {
		return model.PlayInfo{}, err
	}
	url := streamURL(mf.ID, plan)
	if plan.Mode == "direct" {
		return model.PlayInfo{MediaID: mf.ID, Mode: "direct", Status: "ready", Progress: 100, StreamURL: url}, nil
	}
	if e.fileReady(e.outputPath(mf, plan)) {
		return model.PlayInfo{MediaID: mf.ID, Mode: plan.Mode, Height: planHeight(mf, plan), Status: "ready", Progress: 100, StreamURL: url}, nil
	}
	key := jobKey(mf.ID, plan)
	e.mu.Lock()
	defer e.mu.Unlock()
	if j, ok := e.jobs[key]; ok {
		return j.info(), nil
	}
	return e.idleInfo(mf, plan), nil
}

// CancelPrepare aborts queued/running jobs for a media item and discards
// their partial outputs.
func (e *Engine) CancelPrepare(mediaID int64) {
	e.mu.Lock()
	for key, j := range e.jobs {
		if j.MediaID != mediaID {
			continue
		}
		if j.cancel != nil {
			j.cancel()
		}
		delete(e.jobs, key)
	}
	e.mu.Unlock()
}

func (e *Engine) transcodeWorker() {
	for key := range e.queue {
		e.mu.Lock()
		j := e.jobs[key]
		e.mu.Unlock()
		if j == nil {
			continue
		}
		ctx, cancel := context.WithCancel(context.Background())
		e.mu.Lock()
		j.cancel = cancel
		e.mu.Unlock()
		e.runTranscode(ctx, j)
		cancel()
	}
}

func (e *Engine) setJob(j *Job, fn func(*Job)) {
	e.mu.Lock()
	fn(j)
	e.mu.Unlock()
}

func (e *Engine) runTranscode(ctx context.Context, j *Job) {
	mf, err := e.db.MediaFile(ctx, j.MediaID)
	if err != nil {
		e.setJob(j, func(j *Job) { j.Status = "error"; j.Message = "媒体文件不存在" })
		return
	}
	plan := normalizePlan(mf, PlayPlan{Mode: j.Mode, Height: j.Height})
	out := e.outputPath(mf, plan)
	if e.fileReady(out) {
		e.setJob(j, func(j *Job) { j.Status = "ready"; j.Progress = 100 })
		return
	}
	part := e.partPath(out)
	_ = os.Remove(part)
	e.setJob(j, func(j *Job) { j.Status = "running"; j.Progress = 0; j.Message = "" })

	gpu, hwOn := e.resolveHW(ctx)
	if plan.Mode != "transcode" {
		hwOn = false
	}
	run := func(hw, tonemap bool) error {
		args := e.buildArgs(mf, plan, part, hw, gpu, tonemap)
		return e.execFFmpeg(ctx, args, mf.DurationMS, func(pct float64, speed string, eta int64) {
			e.setJob(j, func(j *Job) {
				j.Progress = pct
				j.Speed = speed
				j.ETA = eta
				j.HW = hw
			})
		})
	}
	// Software transcodes of HDR (PQ / HLG) sources tone-map to SDR BT.709 so
	// colours are not washed out. If the ffmpeg build lacks the zscale filter
	// the plain filter chain is used instead.
	runSW := func() error {
		if mf.HDR && plan.Mode == "transcode" {
			if err := run(false, true); err == nil {
				return nil
			} else if ctx.Err() != nil {
				return err
			} else {
				slog.Warn("hdr tonemap failed, falling back to plain software transcode", "media", j.MediaID, "error", err)
				_ = os.Remove(part)
				e.setJob(j, func(j *Job) { j.Progress = 0; j.Speed = ""; j.ETA = 0 })
			}
		}
		return run(false, false)
	}

	if hwOn {
		e.setJob(j, func(j *Job) { j.HW = true })
		if err := run(true, false); err == nil {
			// success on the selected GPU
		} else if ctx.Err() != nil {
			_ = os.Remove(part)
			return
		} else {
			slog.Warn("hardware transcode failed, falling back to software", "media", j.MediaID,
				"gpu", gpu.ID, "backend", gpu.Backend, "error", err)
			_ = os.Remove(part)
			e.setJob(j, func(j *Job) { j.HW = false; j.Progress = 0; j.Speed = ""; j.ETA = 0 })
			if err := runSW(); err != nil {
				e.finishError(ctx, j, part, err)
				return
			}
		}
	} else {
		if err := runSW(); err != nil {
			e.finishError(ctx, j, part, err)
			return
		}
	}
	if ctx.Err() != nil {
		_ = os.Remove(part)
		return
	}
	if err := os.Rename(part, out); err != nil {
		_ = os.Remove(part)
		e.setJob(j, func(j *Job) { j.Status = "error"; j.Message = "保存转码文件失败" })
		return
	}
	now := time.Now()
	_ = os.Chtimes(out, now, now)
	settings := e.Settings(context.Background())
	e.evictDir(e.transcodeDir, settings.TranscodeLimitMB*1024*1024)
	// The cached file is now authoritative (PrepareStatus reports "ready" from
	// disk), so the finished job is removed instead of lingering in the UI.
	e.mu.Lock()
	if e.jobs[j.Key] == j {
		delete(e.jobs, j.Key)
	}
	e.mu.Unlock()
}

func (e *Engine) finishError(ctx context.Context, j *Job, part string, err error) {
	_ = os.Remove(part)
	e.mu.Lock()
	still := e.jobs[j.Key] == j
	if still {
		if ctx.Err() != nil {
			delete(e.jobs, j.Key)
		} else {
			msg := friendlyFFmpegError(err)
			j.Status = "error"
			j.Message = msg
			j.Speed = ""
			j.ETA = 0
		}
	}
	e.mu.Unlock()
	if ctx.Err() == nil {
		slog.Warn("media prepare failed", "media", j.MediaID, "error", err)
	}
}

func friendlyFFmpegError(err error) string {
	msg := err.Error()
	// A SIGKILL almost always means the kernel OOM-killed ffmpeg (4K HDR
	// software transcoding needs roughly 700 MB of RAM).
	if strings.Contains(msg, "signal: killed") {
		return "转码进程被系统终止，通常是内存不足。请把容器的内存上限（mem_limit）提高到 1g 或以上后重试"
	}
	if len(msg) > 300 {
		msg = msg[len(msg)-300:]
	}
	msg = strings.TrimSpace(msg)
	if msg == "" {
		return "转码失败"
	}
	return "转码失败：" + msg
}

// targetHeight returns the output height for a video transcode. 0 means "keep
// the source resolution": explicit targets never upscale a smaller source.
func targetHeight(srcH int, height string) int {
	switch height {
	case "", "source":
		return 0
	case "auto":
		if srcH > 1080 {
			return 1080
		}
		return 0
	}
	n, err := strconv.Atoi(height)
	if err != nil || n <= 0 {
		return 0
	}
	if srcH > 0 && srcH <= n {
		return 0
	}
	return n
}

func (e *Engine) buildArgs(mf store.MediaFile, plan PlayPlan, out string, hw bool, gpu model.GPUInfo, tonemap bool) []string {
	plan = normalizePlan(mf, plan)
	args := []string{"-nostdin", "-hide_banner", "-loglevel", "error", "-y"}
	if mf.Kind == "audio" {
		args = append(args, "-i", mf.FilePath, "-vn", "-map", "0:a:0",
			"-c:a", "libmp3lame", "-b:a", "160k", "-ac", "2",
			"-map_chapters", "-1", "-progress", "pipe:1", "-nostats", out)
		return args
	}
	if plan.Mode == "remux" {
		args = append(args, "-i", mf.FilePath, "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn", "-c:v", "copy")
		switch strings.ToLower(mf.AudioCodec) {
		case "", "aac", "mp3":
			args = append(args, "-c:a", "copy")
		default:
			args = append(args, "-c:a", "aac", "-b:a", "192k", "-ac", "2")
		}
		args = append(args, "-movflags", "+faststart", "-map_chapters", "-1", "-progress", "pipe:1", "-nostats", out)
		return args
	}
	// full transcode to H.264/AAC
	th := targetHeight(mf.Height, plan.Height)
	if hw && gpu.Backend == "vaapi" {
		args = append(args, "-vaapi_device", gpu.Node, "-i", mf.FilePath, "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn")
		if th > 0 && mf.Height > 0 && mf.Width > 0 {
			tw := mf.Width * th / mf.Height
			tw -= tw % 2
			args = append(args, "-vf", fmt.Sprintf("format=nv12,hwupload,scale_vaapi=w=%d:h=%d", tw, th))
		} else {
			args = append(args, "-vf", "format=nv12,hwupload")
		}
		args = append(args, "-c:v", "h264_vaapi", "-qp", "24", "-c:a", "aac", "-b:a", "192k", "-ac", "2",
			"-movflags", "+faststart", "-map_chapters", "-1", "-progress", "pipe:1", "-nostats", out)
		return args
	}
	if hw && gpu.Backend == "nvenc" {
		args = append(args, "-hwaccel", "cuda", "-i", mf.FilePath, "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn")
		if th > 0 {
			args = append(args, "-vf", fmt.Sprintf("scale=-2:%d,setsar=1", th))
		}
		args = append(args, "-c:v", "h264_nvenc", "-preset", "p4", "-cq", "24", "-b:v", "0", "-pix_fmt", "yuv420p",
			"-c:a", "aac", "-b:a", "192k", "-ac", "2",
			"-movflags", "+faststart", "-map_chapters", "-1", "-progress", "pipe:1", "-nostats", out)
		return args
	}
	args = append(args, "-i", mf.FilePath, "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn")
	vf := ""
	if th > 0 {
		// setsar=1 keeps square pixels: without it ffmpeg stores a slightly
		// non-square SAR when the width had to be rounded to an even number.
		vf = fmt.Sprintf("scale=-2:%d:flags=bicubic,setsar=1", th)
	}
	if tonemap && mf.HDR {
		// Downscale first (in 10-bit), then tone-map in linear light and
		// deliver BT.709 so browsers show the colours the way they were graded.
		tm := "zscale=t=linear:npl=100,format=gbrpf32le,zscale=p=bt709,tonemap=hable:desat=0,zscale=t=bt709:m=bt709:r=tv,format=yuv420p"
		if vf != "" {
			vf += "," + tm
		} else {
			vf = tm
		}
		args = append(args, "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709")
	}
	if vf != "" {
		args = append(args, "-vf", vf)
	}
	args = append(args, "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p",
		"-c:a", "aac", "-b:a", "192k", "-ac", "2",
		"-movflags", "+faststart", "-map_chapters", "-1", "-progress", "pipe:1", "-nostats", out)
	return args
}

func (e *Engine) execFFmpeg(ctx context.Context, args []string, durationMS int64, onProgress func(pct float64, speed string, eta int64)) error {
	cmd := exec.CommandContext(ctx, e.ffmpeg, args...)
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	var stderr limitedBuffer
	cmd.Stderr = &stderr
	if err := cmd.Start(); err != nil {
		return err
	}
	var speedVal float64
	sc := bufio.NewScanner(stdout)
	sc.Buffer(make([]byte, 0, 64*1024), 1<<20)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		key, val, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		switch key {
		case "out_time_us", "out_time_ms":
			us, perr := strconv.ParseInt(val, 10, 64)
			if perr != nil || us < 0 {
				continue
			}
			pct := 0.0
			if durationMS > 0 {
				pct = float64(us) / 1000 / float64(durationMS) * 100
				if pct > 99.5 {
					pct = 99.5
				}
			}
			var eta int64
			if speedVal > 0.05 && durationMS > 0 {
				remainMs := float64(durationMS) - float64(us)/1000
				if remainMs > 0 {
					eta = int64(remainMs / 1000 / speedVal)
				}
			}
			onProgress(pct, fmt.Sprintf("%.2fx", speedVal), eta)
		case "speed":
			if f, perr := strconv.ParseFloat(strings.TrimSuffix(val, "x"), 64); perr == nil {
				speedVal = f
			}
		}
	}
	err = cmd.Wait()
	if err != nil {
		msg := strings.TrimSpace(stderr.String())
		if msg == "" {
			msg = err.Error()
		}
		return errors.New(msg)
	}
	return nil
}

type limitedBuffer struct {
	buf bytes.Buffer
}

func (l *limitedBuffer) Write(p []byte) (int, error) {
	if l.buf.Len() < 4096 {
		room := 4096 - l.buf.Len()
		if len(p) > room {
			l.buf.Write(p[:room])
		} else {
			l.buf.Write(p)
		}
	}
	return len(p), nil
}

func (l *limitedBuffer) String() string {
	s := l.buf.String()
	lines := strings.Split(strings.TrimSpace(s), "\n")
	if len(lines) > 3 {
		lines = lines[len(lines)-3:]
	}
	return strings.Join(lines, " | ")
}

// ---------- SSD caches ----------

func dirUsage(dir string) (int64, int) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0, 0
	}
	var total int64
	n := 0
	for _, e := range entries {
		if e.IsDir() || strings.Contains(e.Name(), ".part") {
			continue
		}
		info, err := e.Info()
		if err != nil {
			continue
		}
		total += info.Size()
		n++
	}
	return total, n
}

// evictDir removes the least recently used files until usage drops to 80% of
// limit. Serving a cached file touches its mtime, so mtime doubles as LRU.
func (e *Engine) evictDir(dir string, limit int64) {
	if limit <= 0 {
		return
	}
	type item struct {
		path  string
		mtime int64
		size  int64
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	items := make([]item, 0, len(entries))
	var used int64
	for _, en := range entries {
		if en.IsDir() || strings.Contains(en.Name(), ".part") {
			continue
		}
		info, err := en.Info()
		if err != nil {
			continue
		}
		used += info.Size()
		items = append(items, item{path: filepath.Join(dir, en.Name()), mtime: info.ModTime().UnixNano(), size: info.Size()})
	}
	if used <= limit {
		return
	}
	target := limit * 8 / 10
	sort.Slice(items, func(i, j int) bool { return items[i].mtime < items[j].mtime })
	for _, it := range items {
		if used <= target {
			break
		}
		if err := os.Remove(it.path); err == nil {
			used -= it.size
		}
	}
}

func (e *Engine) clearDir(dir string) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	for _, en := range entries {
		if !en.IsDir() {
			_ = os.Remove(filepath.Join(dir, en.Name()))
		}
	}
}

func (e *Engine) enqueueHot(mf store.MediaFile) {
	if mf.Kind != "audio" || mf.PlayMode != "direct" {
		return
	}
	e.hotMu.Lock()
	if e.hotPending[mf.ID] {
		e.hotMu.Unlock()
		return
	}
	e.hotPending[mf.ID] = true
	e.hotMu.Unlock()
	select {
	case e.hotQueue <- mf.ID:
	default:
		e.hotMu.Lock()
		delete(e.hotPending, mf.ID)
		e.hotMu.Unlock()
	}
}

func (e *Engine) hotWorker() {
	ctx := context.Background()
	for id := range e.hotQueue {
		e.processHot(ctx, id)
		e.hotMu.Lock()
		delete(e.hotPending, id)
		e.hotMu.Unlock()
	}
}

func (e *Engine) processHot(ctx context.Context, id int64) {
	mf, err := e.db.MediaFile(ctx, id)
	if err != nil || mf.Kind != "audio" || mf.PlayMode != "direct" {
		return
	}
	if !e.metaBool(ctx, metaHotEnabled, e.defaultHotMB > 0) {
		return
	}
	hp := e.hotPath(mf)
	if st, err := os.Stat(hp); err == nil && st.Size() > 0 && st.Size() == mf.Size {
		now := time.Now()
		_ = os.Chtimes(hp, now, now)
		return
	}
	if err := copyFileAtomic(mf.FilePath, hp); err != nil {
		slog.Warn("hot cache copy failed", "media", id, "error", err)
		return
	}
	limit := e.metaInt(ctx, metaHotLimitMB, e.defaultHotMB) * 1024 * 1024
	e.evictDir(e.hotDir, limit)
}

func copyFileAtomic(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := dst + ".part"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o640)
	if err != nil {
		return err
	}
	buf := make([]byte, 256*1024)
	if _, err := io.CopyBuffer(out, in, buf); err != nil {
		out.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, dst); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	now := time.Now()
	_ = os.Chtimes(dst, now, now)
	return nil
}
