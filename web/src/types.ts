export type LibraryType = 'movies' | 'series' | 'audiobooks';

export interface User {
  id: number;
  username: string;
  display_name: string;
  role: 'admin' | 'member';
  created_at: number;
}

export interface UserStats {
  completed: number;
  in_progress: number;
}

export interface AuthStatus {
  setup_required: boolean;
  authenticated: boolean;
  user: User | null;
}

export interface RootSetting {
  path: string;
  name?: string;
}

export interface RootCandidate {
  path: string;
  name: string;
  mounted: boolean;
  exists: boolean;
  is_dir: boolean;
  in_use: boolean;
}

export interface LibraryRoot {
  path: string;
  name: string;
  exists: boolean;
  mounted: boolean;
  item_count: number;
  playlist_count: number;
}

export interface LibrarySettings {
  type: LibraryType;
  label: string;
  description: string;
  roots: LibraryRoot[];
  default_dir: string;
  needs_scan: boolean;
  last_scan_at: number;
  item_count: number;
  playlist_count: number;
  duration_ms: number;
}

export interface LibrariesResponse {
  libraries: LibrarySettings[];
  candidates: RootCandidate[];
}

export interface MediaProgress {
  position_ms: number;
  duration_ms: number;
  completed: boolean;
  updated_at: number;
}

export interface PlaylistProgress {
  media_id: number;
  position_ms: number;
  duration_ms: number;
  completed: boolean;
  updated_at: number;
  track_index: number;
  track_count: number;
  percent: number;
}

export interface MediaItem {
  id: number;
  library: LibraryType;
  folder_path: string;
  title: string;
  file_name: string;
  kind: 'video' | 'audio';
  ext: string;
  size: number;
  duration_ms: number;
  width?: number;
  height?: number;
  video_codec?: string;
  audio_codec?: string;
  container?: string;
  play_mode: 'direct' | 'remux' | 'transcode';
  thumb?: string;
  index?: number;
  progress?: MediaProgress | null;
  added_at?: number;
}

export interface FolderItem {
  library: LibraryType;
  path: string;
  name: string;
  cover?: string;
  is_playlist: boolean;
  item_count: number;
  total_count: number;
  duration_ms: number;
  progress?: PlaylistProgress | null;
}

export interface Crumb {
  name: string;
  path: string;
}

export interface BrowseResponse {
  library: LibraryType;
  path: string;
  folder: FolderItem;
  crumbs: Crumb[];
  folders: FolderItem[];
  items: MediaItem[];
}

export interface PlaylistResponse {
  library: LibraryType;
  path: string;
  folder: FolderItem;
  crumbs: Crumb[];
  tracks: MediaItem[];
  duration_ms: number;
  progress: PlaylistProgress | null;
}

export interface Subtitle {
  id: number;
  media_id: number;
  source: 'external' | 'embedded' | 'uploaded';
  label: string;
  lang: string;
  format: string;
  convertible: boolean;
}

export interface MediaDetail extends MediaItem {
  file_path?: string;
  subtitles: Subtitle[];
}

export interface PlayInfo {
  media_id: number;
  mode: 'direct' | 'remux' | 'transcode';
  status: 'ready' | 'queued' | 'running' | 'error' | 'idle';
  progress: number;
  speed?: string;
  eta_seconds?: number;
  message?: string;
  stream_url: string;
  height?: string; // transcode target: auto | source | 1080 | 720 | 480 | 360
  hw?: boolean;
}

export interface GPUInfo {
  id: string;
  kind: 'integrated' | 'discrete' | 'other';
  kind_label: string;
  vendor: string;
  name: string;
  node: string;
  backend: 'vaapi' | 'nvenc' | '';
  available: boolean;
  reason?: string;
}

export interface CacheStatus {
  hot_enabled: boolean;
  hot_limit_bytes: number;
  hot_used_bytes: number;
  hot_files: number;
  transcode_limit_bytes: number;
  transcode_used_bytes: number;
  transcode_files: number;
  hw_accel: boolean;
  hw_available: boolean;
  hw_device: string;
  hw_backend: string;
  hw_choice: string;
  play_policy: string; // auto | direct | remux | transcode
  transcode_height: string; // auto | source | 1080 | 720 | 480 | 360
  gpus: GPUInfo[];
  jobs: PlayInfo[];
}

export interface ScanStatus {
  running: boolean;
  library: string;
  phase: 'idle' | 'walking' | 'processing' | 'done' | 'error' | string;
  total: number;
  done: number;
  current: string;
  started_at: number;
  finished_at: number;
  last_scan: Record<string, number>;
  needs_scan: Record<string, boolean>;
}

export interface ContinueItem {
  kind: 'movie' | 'playlist';
  library: LibraryType;
  folder_path: string;
  media_id: number;
  title: string;
  subtitle: string;
  cover?: string;
  position_ms: number;
  duration_ms: number;
  percent: number;
  track_index?: number;
  track_count?: number;
  updated_at: number;
}

export interface HomeLibrary {
  type: LibraryType;
  label: string;
  enabled: boolean;
  item_count: number;
  playlist_count: number;
  duration_ms: number;
  last_scan_at: number;
  needs_scan: boolean;
  covers: string[];
}

export interface HomeResponse {
  continue: ContinueItem[];
  /** In-progress entries split by library (movies / series / audiobooks). */
  continue_by_library?: Partial<Record<LibraryType, ContinueItem[]>>;
  libraries: HomeLibrary[];
  scan: ScanStatus;
}

/** One random recommendation returned by GET /api/roam. */
export interface RoamItem {
  kind: 'movie' | 'playlist';
  key: string;
  library: LibraryType;
  library_label: string;
  folder_path: string;
  media_id: number;
  title: string;
  subtitle: string;
  cover?: string;
  play_mode?: string;
  duration_ms: number;
  item_count?: number;
  track_index?: number;
  track_count?: number;
  percent?: number;
  progress?: { position_ms: number; duration_ms: number; completed: boolean; updated_at: number };
}

export interface RoamResponse {
  item: RoamItem | null;
  total: number;
}

export interface HealthResponse {
  status: string;
  name: string;
  version: string;
  tls_fingerprint?: string;
  tls_port?: string;
}
