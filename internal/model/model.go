package model

const (
	LibraryMovies     = "movies"
	LibrarySeries     = "series"
	LibraryAudiobooks = "audiobooks"
)

// Libraries lists the three resource libraries in display order.
var Libraries = []string{LibraryMovies, LibrarySeries, LibraryAudiobooks}

func LibraryLabel(library string) string {
	switch library {
	case LibraryMovies:
		return "电影"
	case LibrarySeries:
		return "剧集"
	case LibraryAudiobooks:
		return "有声书"
	default:
		return library
	}
}

func LibraryDescription(library string) string {
	switch library {
	case LibraryMovies:
		return "每部影片单独记住播放进度，按文件夹浏览片名与缩略图。"
	case LibrarySeries:
		return "每个直接包含视频的文件夹就是一个播放列表，自动记住看到第几集、第几秒。"
	case LibraryAudiobooks:
		return "每个直接包含音频的文件夹就是一本书，自动记住听到哪一集、第几秒。"
	default:
		return ""
	}
}

func ValidLibrary(library string) bool {
	return library == LibraryMovies || library == LibrarySeries || library == LibraryAudiobooks
}

type User struct {
	ID          int64  `json:"id"`
	Username    string `json:"username"`
	DisplayName string `json:"display_name"`
	Role        string `json:"role"`
	CreatedAt   int64  `json:"created_at"`
}

type UserStats struct {
	Completed  int `json:"completed"`
	InProgress int `json:"in_progress"`
}

type RootSetting struct {
	Path string `json:"path"`
	Name string `json:"name,omitempty"`
}

type RootCandidate struct {
	Path    string `json:"path"`
	Name    string `json:"name"`
	Mounted bool   `json:"mounted"`
	Exists  bool   `json:"exists"`
	IsDir   bool   `json:"is_dir"`
	InUse   bool   `json:"in_use"`
}

type LibraryRoot struct {
	Path          string `json:"path"`
	Name          string `json:"name"`
	Exists        bool   `json:"exists"`
	Mounted       bool   `json:"mounted"`
	ItemCount     int    `json:"item_count"`
	PlaylistCount int    `json:"playlist_count"`
}

type LibrarySettings struct {
	Type          string        `json:"type"`
	Label         string        `json:"label"`
	Description   string        `json:"description"`
	Roots         []LibraryRoot `json:"roots"`
	DefaultDir    string        `json:"default_dir"`
	NeedsScan     bool          `json:"needs_scan"`
	LastScanAt    int64         `json:"last_scan_at"`
	ItemCount     int           `json:"item_count"`
	PlaylistCount int           `json:"playlist_count"`
	DurationMS    int64         `json:"duration_ms"`
}

type LibrariesResponse struct {
	Libraries  []LibrarySettings `json:"libraries"`
	Candidates []RootCandidate   `json:"candidates"`
}

type MediaProgress struct {
	PositionMS int64 `json:"position_ms"`
	DurationMS int64 `json:"duration_ms"`
	Completed  bool  `json:"completed"`
	UpdatedAt  int64 `json:"updated_at"`
}

type PlaylistProgress struct {
	MediaID    int64   `json:"media_id"`
	PositionMS int64   `json:"position_ms"`
	DurationMS int64   `json:"duration_ms"`
	Completed  bool    `json:"completed"`
	UpdatedAt  int64   `json:"updated_at"`
	TrackIndex int     `json:"track_index"`
	TrackCount int     `json:"track_count"`
	Percent    float64 `json:"percent"`
}

type MediaItem struct {
	ID         int64          `json:"id"`
	Library    string         `json:"library"`
	FolderPath string         `json:"folder_path"`
	Title      string         `json:"title"`
	FileName   string         `json:"file_name"`
	Kind       string         `json:"kind"`
	Ext        string         `json:"ext"`
	Size       int64          `json:"size"`
	DurationMS int64          `json:"duration_ms"`
	Width      int            `json:"width,omitempty"`
	Height     int            `json:"height,omitempty"`
	VideoCodec string         `json:"video_codec,omitempty"`
	AudioCodec string         `json:"audio_codec,omitempty"`
	Container  string         `json:"container,omitempty"`
	PlayMode   string         `json:"play_mode"`
	Thumb      string         `json:"thumb,omitempty"`
	Index      int            `json:"index,omitempty"`
	Progress   *MediaProgress `json:"progress,omitempty"`
	AddedAt    int64          `json:"added_at,omitempty"`
}

type FolderItem struct {
	Library    string            `json:"library"`
	Path       string            `json:"path"`
	Name       string            `json:"name"`
	Cover      string            `json:"cover,omitempty"`
	IsPlaylist bool              `json:"is_playlist"`
	ItemCount  int               `json:"item_count"`
	TotalCount int               `json:"total_count"`
	DurationMS int64             `json:"duration_ms"`
	Progress   *PlaylistProgress `json:"progress,omitempty"`
}

type Crumb struct {
	Name string `json:"name"`
	Path string `json:"path"`
}

type BrowseResponse struct {
	Library string       `json:"library"`
	Path    string       `json:"path"`
	Folder  FolderItem   `json:"folder"`
	Crumbs  []Crumb      `json:"crumbs"`
	Folders []FolderItem `json:"folders"`
	Items   []MediaItem  `json:"items"`
}

type PlaylistResponse struct {
	Library    string            `json:"library"`
	Path       string            `json:"path"`
	Folder     FolderItem        `json:"folder"`
	Crumbs     []Crumb           `json:"crumbs"`
	Tracks     []MediaItem       `json:"tracks"`
	DurationMS int64             `json:"duration_ms"`
	Progress   *PlaylistProgress `json:"progress"`
}

type Subtitle struct {
	ID          int64  `json:"id"`
	MediaID     int64  `json:"media_id"`
	Source      string `json:"source"` // external | embedded | uploaded
	Label       string `json:"label"`
	Lang        string `json:"lang"`
	Format      string `json:"format"`
	Convertible bool   `json:"convertible"`
}

type MediaDetail struct {
	MediaItem
	FilePath  string     `json:"file_path,omitempty"`
	Subtitles []Subtitle `json:"subtitles"`
}

type PlayInfo struct {
	MediaID    int64   `json:"media_id"`
	Mode       string  `json:"mode"`
	Status     string  `json:"status"` // ready | queued | running | error | idle
	Progress   float64 `json:"progress"`
	Speed      string  `json:"speed,omitempty"`
	ETASeconds int64   `json:"eta_seconds,omitempty"`
	Message    string  `json:"message,omitempty"`
	StreamURL  string  `json:"stream_url"`
	Height     string  `json:"height,omitempty"` // transcode target: auto | source | 1080 | 720 | 480 | 360
	HW         bool    `json:"hw,omitempty"`
}

type ScanStatus struct {
	Running    bool             `json:"running"`
	Library    string           `json:"library"`
	Phase      string           `json:"phase"`
	Total      int              `json:"total"`
	Done       int              `json:"done"`
	Current    string           `json:"current"`
	StartedAt  int64            `json:"started_at"`
	FinishedAt int64            `json:"finished_at"`
	LastScan   map[string]int64 `json:"last_scan"`
	NeedsScan  map[string]bool  `json:"needs_scan"`
}

// GPUInfo describes one hardware transcoding device that can be selected for
// decoding/encoding (integrated GPU, discrete GPU or NVIDIA NVENC).
type GPUInfo struct {
	ID        string `json:"id"`         // "auto" is not listed; a concrete id like "/dev/dri/renderD128" or "cuda:0"
	Kind      string `json:"kind"`       // integrated | discrete | other
	KindLabel string `json:"kind_label"` // 核显 | 独显 | 显卡
	Vendor    string `json:"vendor"`
	Name      string `json:"name"`
	Node      string `json:"node"`
	Backend   string `json:"backend"` // vaapi | nvenc
	Available bool   `json:"available"`
	Reason    string `json:"reason,omitempty"`
}

type CacheStatus struct {
	HotEnabled          bool       `json:"hot_enabled"`
	HotLimitBytes       int64      `json:"hot_limit_bytes"`
	HotUsedBytes        int64      `json:"hot_used_bytes"`
	HotFiles            int        `json:"hot_files"`
	TranscodeLimitBytes int64      `json:"transcode_limit_bytes"`
	TranscodeUsedBytes  int64      `json:"transcode_used_bytes"`
	TranscodeFiles      int        `json:"transcode_files"`
	HWAccel             bool       `json:"hw_accel"`
	HWAvailable         bool       `json:"hw_available"`
	HWDevice            string     `json:"hw_device"`
	HWBackend           string     `json:"hw_backend"`
	HWChoice            string     `json:"hw_choice"` // auto | off | <gpu id>
	PlayPolicy          string     `json:"play_policy"`      // auto | direct | remux | transcode
	TranscodeHeight     string     `json:"transcode_height"` // auto | source | 1080 | 720 | 480 | 360
	GPUs                []GPUInfo  `json:"gpus"`
	Jobs                []PlayInfo `json:"jobs"`
}

type ContinueItem struct {
	Kind       string  `json:"kind"` // movie | playlist
	Library    string  `json:"library"`
	FolderPath string  `json:"folder_path"`
	MediaID    int64   `json:"media_id"`
	Title      string  `json:"title"`
	Subtitle   string  `json:"subtitle"`
	Cover      string  `json:"cover,omitempty"`
	PositionMS int64   `json:"position_ms"`
	DurationMS int64   `json:"duration_ms"`
	Percent    float64 `json:"percent"`
	TrackIndex int     `json:"track_index,omitempty"`
	TrackCount int     `json:"track_count,omitempty"`
	UpdatedAt  int64   `json:"updated_at"`
}

type HomeLibrary struct {
	Type          string   `json:"type"`
	Label         string   `json:"label"`
	Enabled       bool     `json:"enabled"`
	ItemCount     int      `json:"item_count"`
	PlaylistCount int      `json:"playlist_count"`
	DurationMS    int64    `json:"duration_ms"`
	LastScanAt    int64    `json:"last_scan_at"`
	NeedsScan     bool     `json:"needs_scan"`
	Covers        []string `json:"covers"`
}

type HomeResponse struct {
	// Continue keeps the newest 12 in-progress entries across all libraries.
	Continue []ContinueItem `json:"continue"`
	// ContinueByLibrary splits in-progress entries into the three libraries so
	// the home page can show movies, series and audiobooks as separate modules.
	ContinueByLibrary map[string][]ContinueItem `json:"continue_by_library"`
	Libraries         []HomeLibrary             `json:"libraries"`
	Scan              ScanStatus                `json:"scan"`
}

// RoamItem is one random recommendation returned by GET /api/roam.
type RoamItem struct {
	Kind         string         `json:"kind"` // movie | playlist
	Key          string         `json:"key"`  // stable key; pass back as exclude= to avoid repeats
	Library      string         `json:"library"`
	LibraryLabel string         `json:"library_label"`
	FolderPath   string         `json:"folder_path"`
	MediaID      int64          `json:"media_id"`
	Title        string         `json:"title"`
	Subtitle     string         `json:"subtitle"`
	Cover        string         `json:"cover,omitempty"`
	PlayMode     string         `json:"play_mode,omitempty"`
	DurationMS   int64          `json:"duration_ms"`
	ItemCount    int            `json:"item_count,omitempty"`
	TrackIndex   int            `json:"track_index,omitempty"`
	TrackCount   int            `json:"track_count,omitempty"`
	Percent      float64        `json:"percent,omitempty"`
	Progress     *MediaProgress `json:"progress,omitempty"`
}

type RoamResponse struct {
	Item  *RoamItem `json:"item"`
	Total int       `json:"total"`
}

type AuthStatus struct {
	SetupRequired bool  `json:"setup_required"`
	Authenticated bool  `json:"authenticated"`
	User          *User `json:"user"`
}
