import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Navigate, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import {
  AlertCircle,
  ArrowLeft,
  Check,
  ChevronLeft,
  ChevronRight,
  Gauge,
  Maximize,
  Minimize,
  Pause,
  Play,
  RefreshCw,
  RotateCcw,
  Subtitles,
  Trash2,
  Upload,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { api, ApiError } from '../api';
import { useToast } from '../context/ToastContext';
import { usePlayer } from '../context/PlayerContext';
import type { LibraryType, MediaDetail, PlayInfo, PlaylistResponse, Subtitle } from '../types';
import { SPEEDS, formatSpeed, formatTime, percentText, speedLabel } from '../lib/format';
import SeekBar from '../components/SeekBar';
import SpeedPicker from '../components/SpeedPicker';
import { Spinner } from '../components/Progress';

const SPEED_KEY = 'vega.speed';
const CUE_KEY = 'vega.cue';
const PLAN_KEY = 'vega.playPlan';
const PLAN_OPTIONS = [
  { key: 'server', label: '自动', desc: '跟随服务器设置（默认智能判断）' },
  { key: 'direct', label: '直连', desc: '原文件直接播放，不转码不转封装' },
  { key: 'remux', label: '转封装', desc: '只换容器为 MP4，画面不重新编码' },
  { key: 'transcode:1080', label: '1080P', desc: '转码为 H.264 / AAC，最高 1080p' },
  { key: 'transcode:720', label: '720P', desc: '转码为 H.264 / AAC，最高 720p，省流量' },
  { key: 'transcode:480', label: '480P', desc: '转码为 H.264 / AAC，最高 480p，适合慢网络' },
];
const CUE_SIZES = [
  { label: '小', value: 24 },
  { label: '中', value: 30 },
  { label: '大', value: 38 },
  { label: '特大', value: 48 },
];

function readPlan(): string {
  try {
    const v = localStorage.getItem(PLAN_KEY);
    if (PLAN_OPTIONS.some((o) => o.key === v)) return v as string;
  } catch {
    /* ignore */
  }
  return 'server';
}

function planBody(plan: string): { mode?: string; height?: string } {
  if (plan === 'server') return {};
  if (plan.startsWith('transcode:')) return { mode: 'transcode', height: plan.slice('transcode:'.length) };
  return { mode: plan };
}

function planQuery(plan: string): string {
  const b = planBody(plan);
  const q = new URLSearchParams();
  if (b.mode) q.set('mode', b.mode);
  if (b.height) q.set('h', b.height);
  const s = q.toString();
  return s ? `?${s}` : '';
}

function planLabel(plan: string): string {
  return PLAN_OPTIONS.find((o) => o.key === plan)?.label ?? '自动';
}

function readSpeed(): number {
  try {
    const v = Number(localStorage.getItem(SPEED_KEY));
    if ((SPEEDS as readonly number[]).includes(v)) return v;
  } catch {
    /* ignore */
  }
  return 1;
}

function readCue(): number {
  try {
    const v = Number(localStorage.getItem(CUE_KEY));
    if (CUE_SIZES.some((c) => c.value === v)) return v;
  } catch {
    /* ignore */
  }
  return 30;
}

function sourceLabel(src: Subtitle['source']): string {
  if (src === 'external') return '外挂';
  if (src === 'embedded') return '内嵌';
  return '上传';
}

function subStorageKey(mediaId: number): string {
  return `vega.sub.${mediaId}`;
}

function readStoredSub(mediaId: number): string | null {
  try {
    return localStorage.getItem(subStorageKey(mediaId));
  } catch {
    return null;
  }
}

function storeSub(mediaId: number, value: string) {
  try {
    localStorage.setItem(subStorageKey(mediaId), value);
  } catch {
    /* ignore */
  }
}

function pickDefaultSub(detail: MediaDetail): number | 'off' {
  const stored = readStoredSub(detail.id);
  if (stored === 'off') return 'off';
  if (stored) {
    const n = Number(stored);
    const found = detail.subtitles.find((s) => s.id === n && s.convertible);
    if (found) return found.id;
  }
  const first = detail.subtitles.find((s) => s.convertible);
  return first ? first.id : 'off';
}

const sleep = (ms: number) => new Promise<void>((r) => window.setTimeout(r, ms));

export default function WatchPage() {
  const params = useParams();
  const [search] = useSearchParams();
  const navigate = useNavigate();
  const { toast } = useToast();

  const mediaId = Number(params.id);
  const ctxLib = (search.get('lib') || '') as LibraryType | '';
  const ctxFolder = search.get('folder') || '';
  const startFresh = search.get('start') === '1';

  // Audio playback (audiobooks) and video playback never overlap: pause the
  // audio player when a video is opened.
  const audioPlayer = usePlayer();
  const audioPlayingRef = useRef(false);
  audioPlayingRef.current = audioPlayer.playing;
  const audioToggleRef = useRef(audioPlayer.toggle);
  audioToggleRef.current = audioPlayer.toggle;

  const rootRef = useRef<HTMLDivElement | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const trackRef = useRef<HTMLTrackElement | null>(null);
  const blobUrlRef = useRef<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const [detail, setDetail] = useState<MediaDetail | null>(null);
  const [info, setInfo] = useState<PlayInfo | null>(null);
  const [fatal, setFatal] = useState<string | null>(null);
  const [playError, setPlayError] = useState<string | null>(null);
  const [ready, setReady] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [buffering, setBuffering] = useState(false);
  const [ended, setEnded] = useState(false);
  const [currentTimeMs, setCurrentTimeMs] = useState(0);
  const [durationMs, setDurationMs] = useState(0);
  const [bufferedMs, setBufferedMs] = useState(0);
  const [scrub, setScrub] = useState<number | null>(null);
  const [speed, setSpeedState] = useState<number>(readSpeed);
  const [muted, setMuted] = useState(false);
  const [showControls, setShowControls] = useState(true);
  const [isFull, setIsFull] = useState(false);
  const [speedOpen, setSpeedOpen] = useState(false);
  const [subOpen, setSubOpen] = useState(false);
  const [plan, setPlan] = useState<string>(readPlan);
  const [planOpen, setPlanOpen] = useState(false);
  const [planBusy, setPlanBusy] = useState(false);
  const [activeSubId, setActiveSubId] = useState<number | 'off'>('off');
  const [cueSize, setCueSize] = useState<number>(readCue);
  const [uploading, setUploading] = useState(false);
  const [subLoading, setSubLoading] = useState(false);
  const [resumeNotice, setResumeNotice] = useState<number>(0);
  const [nextTrack, setNextTrack] = useState<{ id: number; title: string } | null>(null);
  const [ctxName, setCtxName] = useState('');

  const loadedRef = useRef<{ id: number; durationMs: number } | null>(null);
  const appliedRef = useRef(false);
  const startedRef = useRef(false);
  const endedRef = useRef(false);
  const pendingResumeRef = useRef(0);
  const lastSaveRef = useRef({ at: 0, pos: 0 });
  const genRef = useRef(0);
  const hideTimerRef = useRef<number | null>(null);
  const speedRef = useRef(speed);
  const subTokenRef = useRef(0);

  useEffect(() => {
    speedRef.current = speed;
  }, [speed]);

  // ---------- progress saving ----------

  const saveProgress = useCallback((completed: boolean, keepalive = false) => {
    const ld = loadedRef.current;
    const v = videoRef.current;
    if (!ld || !v) return;
    if (!completed && (!appliedRef.current || !startedRef.current)) return;
    const rawDur = isFinite(v.duration) && v.duration > 0 ? v.duration * 1000 : ld.durationMs || 0;
    const dur = Math.round(rawDur);
    let pos = Math.round((isFinite(v.currentTime) ? v.currentTime : 0) * 1000);
    if (completed) pos = Math.max(pos, dur);
    if (dur > 0) pos = Math.min(pos, dur);
    pos = Math.max(0, pos);
    lastSaveRef.current = { at: Date.now(), pos };
    const body = { position_ms: pos, duration_ms: dur, completed };
    if (keepalive) {
      try {
        void fetch(`/api/media/${ld.id}/progress`, {
          method: 'PUT',
          credentials: 'same-origin',
          keepalive: true,
          headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'vega' },
          body: JSON.stringify(body),
        });
      } catch {
        /* ignore */
      }
    } else {
      api<void>(`/media/${ld.id}/progress`, { method: 'PUT', body }).catch(() => {
        /* retried on next tick */
      });
    }
  }, []);

  // ---------- subtitle cue styling ----------

  useEffect(() => {
    let el = document.getElementById('vega-cue-style') as HTMLStyleElement | null;
    if (!el) {
      el = document.createElement('style');
      el.id = 'vega-cue-style';
      document.head.appendChild(el);
    }
    el.textContent = `video[data-vega-video]::cue { font-size: ${cueSize}px; line-height: 1.35; background: rgba(0,0,0,.58); color: #fff; font-family: -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; text-shadow: 0 1px 2px rgba(0,0,0,.6); }`;
  }, [cueSize]);

  // ---------- load media + prepare stream ----------

  useEffect(() => {
    if (!Number.isFinite(mediaId) || mediaId <= 0) {
      setFatal('无效的媒体');
      return;
    }
    let cancelled = false;
    const gen = ++genRef.current;
    if (audioPlayingRef.current) audioToggleRef.current();

    // Flush the previous episode unless it already ended (saved as completed).
    if (loadedRef.current && !endedRef.current) saveProgress(false, true);
    loadedRef.current = null;
    appliedRef.current = false;
    startedRef.current = false;
    endedRef.current = false;
    pendingResumeRef.current = 0;

    const v = videoRef.current;
    if (v) {
      v.pause();
      v.removeAttribute('src');
      v.load();
    }
    setDetail(null);
    setInfo(null);
    setFatal(null);
    setPlayError(null);
    setReady(false);
    setPlaying(false);
    setBuffering(false);
    setEnded(false);
    setBuffering(false);
    setBufferedMs(0);
    setCurrentTimeMs(0);
    setDurationMs(0);
    setResumeNotice(0);
    setSpeedOpen(false);
    setSubOpen(false);
    setPlanOpen(false);
    setShowControls(true);
    setNextTrack(null);
    setCtxName('');
    setActiveSubId('off');
    setScrub(null);

    const fail = (msg: string) => {
      if (cancelled) return;
      setPlayError(msg);
      setBuffering(false);
      setPlaying(false);
    };

    let gotDetail = false;
    void (async () => {
      try {
        const d = await api<MediaDetail>(`/media/${mediaId}`);
        if (cancelled) return;
        if (d.kind !== 'video') {
          setFatal('这不是视频文件');
          return;
        }
        gotDetail = true;
        setDetail(d);
        setDurationMs(d.duration_ms);
        setActiveSubId(pickDefaultSub(d));

        const p = d.progress;
        const dur = p?.duration_ms || d.duration_ms || 0;
        let resume = 0;
        if (!startFresh && p && !p.completed && p.position_ms > 3000 && (!dur || p.position_ms < dur - 5000)) {
          resume = p.position_ms;
        }
        pendingResumeRef.current = resume;
        setCurrentTimeMs(resume);
        if (resume > 0) {
          setResumeNotice(resume);
          window.setTimeout(() => {
            if (!cancelled) setResumeNotice(0);
          }, 4500);
        }

        let pi = await api<PlayInfo>(`/media/${mediaId}/prepare`, { method: 'POST', body: planBody(plan) });
        while (!cancelled && gen === genRef.current) {
          if (pi.status === 'ready') {
            setInfo(pi);
            const el = videoRef.current;
            if (!el) return;
            loadedRef.current = { id: mediaId, durationMs: d.duration_ms || 0 };
            setBuffering(true);
            el.src = pi.stream_url;
            // load() resets playbackRate to defaultPlaybackRate, so the
            // remembered speed must be applied after load() to stick.
            el.defaultPlaybackRate = speedRef.current;
            el.load();
            el.playbackRate = speedRef.current;
            setReady(true);
            const pr = el.play();
            if (pr) {
              pr.catch((err: DOMException) => {
                if (cancelled) return;
                if (err && (err.name === 'NotAllowedError' || err.name === 'AbortError')) {
                  setBuffering(false);
                  return;
                }
                fail('播放失败：' + (err?.message || '未知错误'));
              });
            }
            return;
          }
          if (pi.status === 'error') {
            setInfo(pi);
            setPlayError(pi.message || '视频准备失败');
            return;
          }
          setInfo(pi);
          await sleep(700);
          if (cancelled) return;
          pi = await api<PlayInfo>(`/media/${mediaId}/prepare${planQuery(plan)}`, { method: 'GET' });
        }
      } catch (e) {
        if (cancelled) return;
        const msg = e instanceof ApiError ? e.message : '加载失败，请重试';
        if (!gotDetail) setFatal(msg);
        else setPlayError(msg);
      }
    })();

    return () => {
      cancelled = true;
      if (loadedRef.current && appliedRef.current && startedRef.current && !endedRef.current) {
        saveProgress(false, true);
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mediaId, startFresh, plan]);

  // ---------- playlist context (for "下一集") ----------

  useEffect(() => {
    if (!ctxLib || !ctxFolder || ctxLib === 'movies') return;
    let cancelled = false;
    api<PlaylistResponse>(`/playlist?library=${encodeURIComponent(ctxLib)}&path=${encodeURIComponent(ctxFolder)}`)
      .then((res) => {
        if (cancelled) return;
        setCtxName(res.folder.name);
        const i = res.tracks.findIndex((t) => t.id === mediaId);
        if (i >= 0 && i < res.tracks.length - 1) {
          const n = res.tracks[i + 1];
          setNextTrack({ id: n.id, title: n.title });
        } else {
          setNextTrack(null);
        }
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [ctxLib, ctxFolder, mediaId]);

  const nextHref = useMemo(() => {
    if (!nextTrack) return '';
    return `/watch/${nextTrack.id}?lib=${encodeURIComponent(ctxLib)}&folder=${encodeURIComponent(ctxFolder)}`;
  }, [nextTrack, ctxLib, ctxFolder]);

  // ---------- video element events ----------

  useEffect(() => {
    const v = videoRef.current;
    if (!v) return;

    const onLoadedMetadata = () => {
      if (!loadedRef.current) return;
      const d = isFinite(v.duration) && v.duration > 0 ? v.duration * 1000 : loadedRef.current.durationMs || 0;
      setDurationMs(d);
      if (!appliedRef.current) {
        const r = pendingResumeRef.current;
        if (r > 0) {
          const maxT = isFinite(v.duration) && v.duration > 0 ? Math.max(0, v.duration - 0.5) : r / 1000;
          try {
            v.currentTime = Math.min(r / 1000, maxT);
          } catch {
            /* ignore */
          }
          startedRef.current = true;
        }
        appliedRef.current = true;
      }
    };
    const onTimeUpdate = () => {
      if (!loadedRef.current) return;
      const ms = v.currentTime * 1000;
      setCurrentTimeMs(ms);
      if (
        appliedRef.current &&
        startedRef.current &&
        !endedRef.current &&
        Date.now() - lastSaveRef.current.at > 5000 &&
        Math.abs(ms - lastSaveRef.current.pos) > 1500
      ) {
        saveProgress(false);
      }
    };
    const onProgress = () => {
      if (!loadedRef.current) return;
      try {
        const t = v.currentTime;
        let end = 0;
        for (let i = 0; i < v.buffered.length; i++) {
          if (v.buffered.start(i) <= t + 0.5 && v.buffered.end(i) >= t - 0.5) {
            end = Math.max(end, v.buffered.end(i));
          }
        }
        setBufferedMs(end * 1000);
      } catch {
        /* ignore */
      }
    };
    const onPlay = () => {
      if (!loadedRef.current) return;
      startedRef.current = true;
      endedRef.current = false;
      setEnded(false);
      setPlaying(true);
      setPlayError(null);
    };
    const onPause = () => {
      setPlaying(false);
      if (loadedRef.current && appliedRef.current && startedRef.current && !endedRef.current) {
        saveProgress(false);
      }
    };
    const onPlaying = () => {
      if (!loadedRef.current) return;
      setBuffering(false);
      setPlaying(true);
    };
    const onCanPlay = () => {
      if (loadedRef.current) setBuffering(false);
    };
    const onWaiting = () => {
      if (loadedRef.current) setBuffering(true);
    };
    const onEnded = () => {
      if (!loadedRef.current) return;
      endedRef.current = true;
      saveProgress(true, true);
      setEnded(true);
      setPlaying(false);
      setShowControls(true);
    };
    const onVideoError = () => {
      if (!loadedRef.current) return;
      const code = v.error?.code;
      let msg = '视频播放失败，请重试';
      if (code === 2) msg = '网络中断，视频加载失败';
      if (code === 3) msg = '视频解码失败，设备可能不支持该格式；可在右下角切换播放方式（如 720P 转码）';
      if (code === 4) msg = '视频无法播放，文件可能已损坏或格式不受支持；可在右下角切换播放方式';
      setPlayError(msg);
      setBuffering(false);
      setPlaying(false);
    };

    v.addEventListener('loadedmetadata', onLoadedMetadata);
    v.addEventListener('timeupdate', onTimeUpdate);
    v.addEventListener('progress', onProgress);
    v.addEventListener('play', onPlay);
    v.addEventListener('pause', onPause);
    v.addEventListener('playing', onPlaying);
    v.addEventListener('canplay', onCanPlay);
    v.addEventListener('waiting', onWaiting);
    v.addEventListener('ended', onEnded);
    v.addEventListener('error', onVideoError);
    return () => {
      v.removeEventListener('loadedmetadata', onLoadedMetadata);
      v.removeEventListener('timeupdate', onTimeUpdate);
      v.removeEventListener('progress', onProgress);
      v.removeEventListener('play', onPlay);
      v.removeEventListener('pause', onPause);
      v.removeEventListener('playing', onPlaying);
      v.removeEventListener('canplay', onCanPlay);
      v.removeEventListener('waiting', onWaiting);
      v.removeEventListener('ended', onEnded);
      v.removeEventListener('error', onVideoError);
    };
  }, [saveProgress]);

  // Save progress when the page is hidden / closed / backgrounded.
  useEffect(() => {
    const flush = () => {
      if (loadedRef.current && appliedRef.current && startedRef.current && !endedRef.current) {
        saveProgress(false, true);
      }
    };
    const onVis = () => {
      if (document.visibilityState === 'hidden') flush();
    };
    window.addEventListener('pagehide', flush);
    window.addEventListener('beforeunload', flush);
    document.addEventListener('visibilitychange', onVis);
    return () => {
      window.removeEventListener('pagehide', flush);
      window.removeEventListener('beforeunload', flush);
      document.removeEventListener('visibilitychange', onVis);
    };
  }, [saveProgress]);

  // Fullscreen state.
  useEffect(() => {
    const onFs = () => setIsFull(!!document.fullscreenElement);
    document.addEventListener('fullscreenchange', onFs);
    return () => document.removeEventListener('fullscreenchange', onFs);
  }, []);

  // ---------- controls auto-hide ----------

  const bump = useCallback(() => {
    setShowControls(true);
    if (hideTimerRef.current) window.clearTimeout(hideTimerRef.current);
    hideTimerRef.current = window.setTimeout(() => {
      const v = videoRef.current;
      if (v && !v.paused && !speedOpen && !subOpen && !planOpen) setShowControls(false);
    }, 3200);
  }, [speedOpen, subOpen, planOpen]);

  useEffect(() => {
    bump();
    return () => {
      if (hideTimerRef.current) window.clearTimeout(hideTimerRef.current);
    };
  }, [bump, playing, ended, speedOpen, subOpen, planOpen]);

  // ---------- actions ----------

  const togglePlay = useCallback(() => {
    const v = videoRef.current;
    if (!v || !loadedRef.current) return;
    if (v.paused) {
      if (endedRef.current) {
        try {
          v.currentTime = 0;
        } catch {
          /* ignore */
        }
        endedRef.current = false;
        setEnded(false);
      }
      const pr = v.play();
      if (pr) {
        pr.catch((err: DOMException) => {
          if (err && err.name !== 'AbortError') setPlayError('播放失败，请重试');
        });
      }
    } else {
      v.pause();
    }
    bump();
  }, [bump]);

  const seekTo = useCallback(
    (ms: number) => {
      const v = videoRef.current;
      if (!v || !loadedRef.current) return;
      const maxMs = (isFinite(v.duration) && v.duration > 0 ? v.duration * 1000 : durationMs) - 100;
      const t = Math.max(0, Math.min(Math.max(0, maxMs), ms));
      try {
        v.currentTime = t / 1000;
      } catch {
        /* ignore */
      }
      setCurrentTimeMs(t);
      if (endedRef.current && t < durationMs - 1000) {
        endedRef.current = false;
        setEnded(false);
      }
      if (appliedRef.current) {
        startedRef.current = true;
        saveProgress(false);
      }
      bump();
    },
    [durationMs, saveProgress, bump],
  );

  const setSpeed = useCallback((rate: number) => {
    const r = (SPEEDS as readonly number[]).includes(rate) ? rate : 1;
    setSpeedState(r);
    speedRef.current = r;
    if (videoRef.current) {
      try {
        videoRef.current.playbackRate = r;
      } catch {
        /* ignore */
      }
    }
    try {
      localStorage.setItem(SPEED_KEY, String(r));
    } catch {
      /* ignore */
    }
  }, []);

  const toggleMute = useCallback(() => {
    const v = videoRef.current;
    if (!v) return;
    v.muted = !v.muted;
    setMuted(v.muted);
  }, []);

  const toggleFull = useCallback(() => {
    const el = rootRef.current;
    if (!el) return;
    if (document.fullscreenElement) {
      void document.exitFullscreen().catch(() => undefined);
    } else {
      void el.requestFullscreen?.().catch(() => undefined);
    }
  }, []);

  const retryPrepare = useCallback(() => {
    if (!detail) return;
    setPlayError(null);
    setInfo(null);
    const myId = detail.id;
    const gen = ++genRef.current;
    const v = videoRef.current;
    if (v) {
      v.pause();
      v.removeAttribute('src');
      v.load();
    }
    loadedRef.current = null;
    appliedRef.current = false;
    startedRef.current = false;
    endedRef.current = false;
    setReady(false);
    setEnded(false);
    setPlaying(false);
    setBuffering(true);
    void (async () => {
      try {
        let pi = await api<PlayInfo>(`/media/${myId}/prepare`, { method: 'POST', body: planBody(plan) });
        while (gen === genRef.current) {
          if (pi.status === 'ready') {
            setInfo(pi);
            const el = videoRef.current;
            if (!el) return;
            loadedRef.current = { id: myId, durationMs: detail.duration_ms || 0 };
            el.src = pi.stream_url;
            // load() resets playbackRate to defaultPlaybackRate, so the
            // remembered speed must be applied after load() to stick.
            el.defaultPlaybackRate = speedRef.current;
            el.load();
            el.playbackRate = speedRef.current;
            setReady(true);
            const pr = el.play();
            if (pr) pr.catch(() => setBuffering(false));
            return;
          }
          if (pi.status === 'error') {
            setInfo(pi);
            setPlayError(pi.message || '视频准备失败');
            setBuffering(false);
            return;
          }
          setInfo(pi);
          await sleep(700);
          if (gen !== genRef.current) return;
          pi = await api<PlayInfo>(`/media/${myId}/prepare${planQuery(plan)}`, { method: 'GET' });
        }
      } catch (e) {
        setPlayError(e instanceof ApiError ? e.message : '视频准备失败，请重试');
        setBuffering(false);
      }
    })();
  }, [detail, plan]);

  // Switch playback mode / quality mid-playback: persist the current position
  // first so the new prepare resumes from the same spot.
  const applyPlan = useCallback(
    async (next: string) => {
      setPlanOpen(false);
      if (next === plan || planBusy) return;
      const ld = loadedRef.current;
      const v = videoRef.current;
      if (ld && appliedRef.current && startedRef.current && !endedRef.current && v) {
        const rawDur = isFinite(v.duration) && v.duration > 0 ? v.duration * 1000 : ld.durationMs || 0;
        const dur = Math.round(rawDur);
        let pos = Math.round((isFinite(v.currentTime) ? v.currentTime : 0) * 1000);
        if (dur > 0) pos = Math.min(pos, dur);
        pos = Math.max(0, pos);
        setPlanBusy(true);
        try {
          await api<void>(`/media/${ld.id}/progress`, { method: 'PUT', body: { position_ms: pos, duration_ms: dur, completed: false } });
        } catch {
          /* the regular save path retries */
        }
        setPlanBusy(false);
      }
      try {
        localStorage.setItem(PLAN_KEY, next);
      } catch {
        /* ignore */
      }
      setPlan(next);
    },
    [plan, planBusy],
  );

  const replay = useCallback(() => {
    const v = videoRef.current;
    if (!v) return;
    endedRef.current = false;
    setEnded(false);
    try {
      v.currentTime = 0;
    } catch {
      /* ignore */
    }
    setCurrentTimeMs(0);
    const pr = v.play();
    if (pr) pr.catch(() => undefined);
    bump();
  }, [bump]);

  const goBack = useCallback(() => {
    if (loadedRef.current && appliedRef.current && startedRef.current && !endedRef.current) {
      saveProgress(false, true);
    }
    if (ctxLib && ctxFolder && ctxLib !== 'movies') {
      navigate(`/playlist/${ctxLib}?path=${encodeURIComponent(ctxFolder)}`);
    } else if (window.history.length > 1) {
      navigate(-1);
    } else {
      navigate(`/browse/${detail?.library || 'movies'}`);
    }
  }, [ctxLib, ctxFolder, detail, navigate, saveProgress]);

  const goNext = useCallback(() => {
    if (!nextTrack) return;
    if (loadedRef.current && appliedRef.current && startedRef.current && !endedRef.current) {
      saveProgress(false, true);
    }
    navigate(nextHref);
  }, [nextTrack, nextHref, navigate, saveProgress]);

  // Auto-advance to the next episode when a series episode ends.
  useEffect(() => {
    if (!ended || !nextTrack || !nextHref) return;
    const t = window.setTimeout(() => {
      navigate(nextHref, { replace: true });
    }, 900);
    return () => window.clearTimeout(t);
  }, [ended, nextTrack, nextHref, navigate]);

  // ---------- subtitles ----------

  const refreshDetail = useCallback(async () => {
    try {
      const d = await api<MediaDetail>(`/media/${mediaId}`);
      setDetail(d);
      return d;
    } catch {
      return null;
    }
  }, [mediaId]);

  // Load the selected subtitle as a Blob URL into the <track> element.
  useEffect(() => {
    const el = trackRef.current;
    const token = ++subTokenRef.current;
    if (blobUrlRef.current) {
      URL.revokeObjectURL(blobUrlRef.current);
      blobUrlRef.current = null;
    }
    if (!el) return;
    if (!detail || activeSubId === 'off') {
      try {
        el.track.mode = 'disabled';
      } catch {
        /* ignore */
      }
      el.removeAttribute('src');
      return;
    }
    if (detail.id !== mediaId) return;
    let cancelled = false;
    setSubLoading(true);
    void (async () => {
      try {
        const res = await fetch(`/api/media/${mediaId}/subtitles/${activeSubId}`, { credentials: 'same-origin' });
        if (cancelled || token !== subTokenRef.current) return;
        if (!res.ok) {
          let msg = '字幕加载失败';
          try {
            const j = await res.json();
            if (j && j.error) msg = String(j.error);
          } catch {
            /* ignore */
          }
          toast(msg, 'error');
          setActiveSubId('off');
          return;
        }
        const text = await res.text();
        if (cancelled || token !== subTokenRef.current) return;
        const url = URL.createObjectURL(new Blob([text], { type: 'text/vtt' }));
        blobUrlRef.current = url;
        el.src = url;
        el.default = true;
        const t = el.track;
        if (t) t.mode = 'showing';
        // Some browsers need a nudge after load.
        window.setTimeout(() => {
          try {
            if (el.track) el.track.mode = 'showing';
          } catch {
            /* ignore */
          }
        }, 120);
      } catch {
        if (!cancelled && token === subTokenRef.current) toast('字幕加载失败，请检查网络后重试', 'error');
      } finally {
        if (!cancelled && token === subTokenRef.current) setSubLoading(false);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [activeSubId, detail, mediaId, toast]);

  // Keep the track element in sync when metadata loads after src assignment.
  useEffect(() => {
    const el = trackRef.current;
    if (!el) return;
    const onLoad = () => {
      try {
        if (activeSubId !== 'off' && el.track) el.track.mode = 'showing';
      } catch {
        /* ignore */
      }
    };
    const onErr = () => {
      if (activeSubId !== 'off') toast('字幕文件解析失败，已关闭字幕', 'error');
      setActiveSubId('off');
    };
    el.addEventListener('load', onLoad);
    el.addEventListener('error', onErr);
    return () => {
      el.removeEventListener('load', onLoad);
      el.removeEventListener('error', onErr);
    };
  }, [activeSubId, toast]);

  // Clean up blob URLs on unmount.
  useEffect(() => {
    return () => {
      if (blobUrlRef.current) URL.revokeObjectURL(blobUrlRef.current);
    };
  }, []);

  const chooseSub = (id: number | 'off') => {
    setActiveSubId(id);
    if (detail) storeSub(detail.id, String(id));
  };

  const onUploadClick = () => {
    fileInputRef.current?.click();
  };

  const onFilePicked = async (file: File | null | undefined) => {
    if (!file || !detail) return;
    const ext = (file.name.split('.').pop() || '').toLowerCase();
    if (!['srt', 'vtt', 'ass', 'ssa'].includes(ext)) {
      toast('只支持 .srt、.vtt、.ass、.ssa 字幕文件', 'error');
      return;
    }
    if (file.size > 5 * 1024 * 1024) {
      toast('字幕文件不能超过 5 MB', 'error');
      return;
    }
    setUploading(true);
    try {
      const fd = new FormData();
      fd.append('file', file, file.name);
      const res = await api<{ subtitle: Subtitle }>(`/media/${mediaId}/subtitles`, { body: fd });
      await refreshDetail();
      setActiveSubId(res.subtitle.id);
      storeSub(mediaId, String(res.subtitle.id));
      toast(`字幕「${res.subtitle.label}」已上传并启用`, 'success');
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '字幕上传失败', 'error');
    } finally {
      setUploading(false);
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  };

  const deleteSub = async (sub: Subtitle) => {
    if (!window.confirm(`删除上传的字幕「${sub.label}」？`)) return;
    try {
      await api<void>(`/media/${mediaId}/subtitles/${sub.id}`, { method: 'DELETE' });
      const d = await refreshDetail();
      if (activeSubId === sub.id) {
        const next: number | 'off' = d ? pickDefaultSub(d) : 'off';
        setActiveSubId(next);
        if (d) storeSub(d.id, String(next));
      }
      toast('字幕已删除', 'success');
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '删除字幕失败', 'error');
    }
  };

  const changeCueSize = (v: number) => {
    setCueSize(v);
    try {
      localStorage.setItem(CUE_KEY, String(v));
    } catch {
      /* ignore */
    }
  };

  // ---------- keyboard shortcuts ----------

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement | null;
      if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.tagName === 'BUTTON' || t.isContentEditable)) return;
      if (e.key === 'Escape') {
        if (speedOpen || subOpen || planOpen) {
          setSpeedOpen(false);
          setSubOpen(false);
          setPlanOpen(false);
        }
        return;
      }
      if (!loadedRef.current) return;
      switch (e.key) {
        case ' ':
        case 'k':
        case 'K':
          e.preventDefault();
          togglePlay();
          break;
        case 'ArrowLeft':
          e.preventDefault();
          seekTo((videoRef.current?.currentTime || 0) * 1000 - (e.shiftKey ? 30000 : 5000));
          break;
        case 'ArrowRight':
          e.preventDefault();
          seekTo((videoRef.current?.currentTime || 0) * 1000 + (e.shiftKey ? 30000 : 5000));
          break;
        case 'f':
        case 'F':
          toggleFull();
          break;
        case 'm':
        case 'M':
          toggleMute();
          break;
        default:
          break;
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [togglePlay, seekTo, toggleFull, toggleMute, speedOpen, subOpen, planOpen]);

  if (!Number.isFinite(mediaId) || mediaId <= 0) return <Navigate to="/" replace />;

  const total = durationMs || detail?.duration_ms || 0;
  const shown = scrub ?? currentTimeMs;
  const prep = info && (info.status === 'queued' || info.status === 'running');
  const prepPct = info ? Math.max(0, Math.min(100, info.progress || 0)) : 0;
  const showCenterPlay = ready && !playing && !ended && !playError && !buffering && !prep;
  const controlsCls = showControls || !playing || ended || speedOpen || subOpen || planOpen ? '' : 'is-hidden';

  return (
    <div
      ref={rootRef}
      className={`watch ${controlsCls} ${isFull ? 'is-full' : ''}`}
      onMouseMove={bump}
      onTouchStart={bump}
    >
      <div className="watch-stage">
        <video
          ref={videoRef}
          data-vega-video
          className="watch-video"
          playsInline
          preload="auto"
          onClick={() => {
            if (speedOpen || subOpen || planOpen) {
              setSpeedOpen(false);
              setSubOpen(false);
              setPlanOpen(false);
              return;
            }
            if (ready && !ended) togglePlay();
          }}
          onDoubleClick={toggleFull}
        >
          <track ref={trackRef} kind="subtitles" label="字幕" srcLang="zh" />
        </video>

        {(speedOpen || subOpen || planOpen) && (
          <div
            className="watch-pop-backdrop"
            onClick={() => {
              setSpeedOpen(false);
              setSubOpen(false);
              setPlanOpen(false);
            }}
          />
        )}

        {/* Top bar */}
        <div className="watch-top">
          <button type="button" className="watch-icon-btn" onClick={goBack} aria-label="返回">
            <ArrowLeft size={22} />
          </button>
          <div className="watch-title">
            <strong>{detail?.title || '正在打开…'}</strong>
            {detail && (
              <small>
                {ctxName ? `${ctxName} · ` : ''}
                {detail.file_name}
              </small>
            )}
          </div>
          <div className="watch-top-right">
            {resumeNotice > 0 && (
              <span className="watch-chip watch-chip-accent">
                <RotateCcw size={13} /> 已从 {formatTime(resumeNotice)} 继续播放
              </span>
            )}
            {ready && info && (
              <span className="watch-chip">
                <Gauge size={13} /> {speedLabel(info.mode)}
                {info.mode === 'transcode' && info.height && info.height !== 'auto'
                  ? ` · ${info.height === 'source' ? '原分辨率' : `${info.height}p`}`
                  : ''}
                {info.hw ? ' · 硬件加速' : ''}
              </span>
            )}
          </div>
        </div>

        {/* Center overlays */}
        <div className="watch-center">
          {fatal ? (
            <div className="watch-card" role="alert">
              <AlertCircle size={30} />
              <h3>无法打开这部影片</h3>
              <p>{fatal}</p>
              <div className="watch-card-actions">
                <button type="button" className="btn btn-secondary" onClick={goBack}>
                  <ArrowLeft size={16} /> 返回
                </button>
                <button type="button" className="btn btn-primary" onClick={() => window.location.reload()}>
                  <RefreshCw size={16} /> 重试
                </button>
              </div>
            </div>
          ) : !detail ? (
            <div className="watch-center-status">
              <Spinner size={30} />
              <span>正在读取影片信息…</span>
            </div>
          ) : prep ? (
            <div className="watch-card" aria-live="polite">
              <Spinner size={28} />
              <h3>{info?.status === 'queued' ? '已加入转码队列' : info?.mode === 'remux' ? '正在转封装' : '正在转码'}</h3>
              <p>
                {info?.status === 'queued'
                  ? '前面还有任务，完成后会自动开始播放。'
                  : info?.mode === 'remux'
                    ? '画面不重新编码，只把容器换成浏览器可直接播放的 MP4，通常很快。'
                    : '首次播放需要转换格式，完成后会缓存到固态盘，下次秒开。'}
              </p>
              <div className="watch-progress">
                <div className="watch-progress-track">
                  <span style={{ width: `${prepPct}%` }} />
                </div>
                <div className="watch-progress-meta">
                  <span>{percentText(prepPct)}</span>
                  {info?.speed ? <span>{info.speed}</span> : null}
                  {info?.eta_seconds ? <span>剩余约 {formatTime(info.eta_seconds * 1000)}</span> : null}
                  {info?.hw ? <span className="watch-hw">硬件加速</span> : null}
                </div>
              </div>
              <div className="watch-card-actions">
                <button type="button" className="btn btn-secondary" onClick={goBack}>
                  返回
                </button>
              </div>
            </div>
          ) : playError ? (
            <div className="watch-card" role="alert">
              <AlertCircle size={30} />
              <h3>播放遇到问题</h3>
              <p>{playError}</p>
              <div className="watch-card-actions">
                <button type="button" className="btn btn-secondary" onClick={goBack}>
                  <ArrowLeft size={16} /> 返回
                </button>
                <button type="button" className="btn btn-primary" onClick={retryPrepare}>
                  <RefreshCw size={16} /> 重试
                </button>
              </div>
            </div>
          ) : ended ? (
            <div className="watch-card">
              <Check size={30} />
              <h3>播放完毕</h3>
              <p>
                {nextTrack
                  ? `即将自动播放下一集：${nextTrack.title}`
                  : ctxName
                    ? `「${ctxName}」已经全部看完，进度已保存。`
                    : '进度已保存。'}
              </p>
              <div className="watch-card-actions">
                <button type="button" className="btn btn-secondary" onClick={replay}>
                  <RotateCcw size={16} /> 重播
                </button>
                {nextTrack && (
                  <button type="button" className="btn btn-primary" onClick={goNext}>
                    立即播放下一集 <ChevronRight size={16} />
                  </button>
                )}
                <button type="button" className="btn btn-ghost" onClick={goBack}>
                  返回
                </button>
              </div>
            </div>
          ) : showCenterPlay ? (
            <button type="button" className="watch-big-play" onClick={togglePlay} aria-label="播放">
              <Play size={34} fill="currentColor" />
            </button>
          ) : ready && buffering && !playing ? (
            <div className="watch-center-status">
              <Spinner size={30} />
            </div>
          ) : null}
        </div>

        {/* Bottom controls */}
        <div className="watch-bottom">
          <div className="watch-seek">
            <SeekBar
              value={shown}
              max={total}
              buffered={bufferedMs}
              onSeek={seekTo}
              onScrub={(v) => setScrub(v)}
              disabled={!ready || total <= 0}
              ariaLabel="视频进度"
            />
          </div>
          <div className="watch-ctl-row">
            <div className="watch-ctl-left">
              <button type="button" className="watch-icon-btn" onClick={togglePlay} disabled={!ready} aria-label={playing ? '暂停' : '播放'}>
                {buffering && playing ? <Spinner size={20} /> : playing ? <Pause size={24} fill="currentColor" /> : <Play size={24} fill="currentColor" />}
              </button>
              {ctxName && (
                <button type="button" className="watch-icon-btn" onClick={goBack} aria-label="返回剧集列表" title="返回剧集列表">
                  <ChevronLeft size={22} />
                </button>
              )}
              {nextTrack && (
                <button type="button" className="watch-icon-btn" onClick={goNext} aria-label="下一集" title={`下一集：${nextTrack.title}`}>
                  <ChevronRight size={22} />
                </button>
              )}
              <span className="watch-time">
                {formatTime(shown)} <i>/</i> {formatTime(total)}
              </span>
            </div>
            <div className="watch-ctl-right">
              <button
                type="button"
                className={`watch-plan-btn ${planOpen ? 'is-active' : ''}`}
                onClick={() => {
                  setPlanOpen((v) => !v);
                  setSpeedOpen(false);
                  setSubOpen(false);
                }}
                aria-label="播放方式与清晰度"
                title="播放方式与清晰度"
              >
                {planBusy ? <Spinner size={14} /> : planLabel(plan)}
              </button>
              <button
                type="button"
                className={`watch-pill-btn ${speedOpen ? 'is-active' : ''}`}
                onClick={() => {
                  setSpeedOpen((v) => !v);
                  setSubOpen(false);
                  setPlanOpen(false);
                }}
                aria-label="播放速度"
              >
                {formatSpeed(speed)}
              </button>
              <button
                type="button"
                className={`watch-icon-btn ${subOpen ? 'is-active' : ''} ${activeSubId !== 'off' ? 'has-sub' : ''}`}
                onClick={() => {
                  setSubOpen((v) => !v);
                  setSpeedOpen(false);
                  setPlanOpen(false);
                }}
                aria-label="字幕"
                title="字幕"
              >
                <Subtitles size={21} />
              </button>
              <button type="button" className="watch-icon-btn" onClick={toggleMute} aria-label={muted ? '取消静音' : '静音'}>
                {muted ? <VolumeX size={21} /> : <Volume2 size={21} />}
              </button>
              <button type="button" className="watch-icon-btn" onClick={toggleFull} aria-label={isFull ? '退出全屏' : '全屏'}>
                {isFull ? <Minimize size={20} /> : <Maximize size={20} />}
              </button>
            </div>
          </div>

          {planOpen && (
            <div className="watch-pop watch-pop-plan" role="dialog" aria-label="播放方式与清晰度">
              <div className="watch-pop-head">
                <strong>播放方式与清晰度</strong>
                {planBusy && <Spinner size={14} />}
                <button type="button" className="icon-btn" onClick={() => setPlanOpen(false)} aria-label="关闭">
                  <X size={16} />
                </button>
              </div>
              <div className="sub-list">
                {PLAN_OPTIONS.map((o) => {
                  const active = plan === o.key;
                  return (
                    <div key={o.key} className={`sub-item-row ${active ? 'is-active' : ''}`}>
                      <button type="button" className="sub-item" onClick={() => void applyPlan(o.key)}>
                        <span className="sub-radio">{active ? <Check size={13} /> : null}</span>
                        <span className="sub-name">
                          {o.label}
                          <small>{o.desc}</small>
                        </span>
                      </button>
                    </div>
                  );
                })}
              </div>
              <small className="watch-pop-note">
                「自动」跟随服务器设置；切换后从当前位置继续播放，选择会被记住。直连不支持的格式可换回自动或选分辨率转码。
              </small>
            </div>
          )}

          {speedOpen && (
            <div className="watch-pop watch-pop-speed" role="dialog" aria-label="播放速度">
              <div className="watch-pop-head">
                <strong>播放速度</strong>
                <button type="button" className="icon-btn" onClick={() => setSpeedOpen(false)} aria-label="关闭">
                  <X size={16} />
                </button>
              </div>
              <SpeedPicker value={speed} onChange={setSpeed} />
              <small className="watch-pop-note">倍速同样适用于剧集与有声书，会记住你的选择。</small>
            </div>
          )}

          {subOpen && detail && (
            <div className="watch-pop watch-pop-subs" role="dialog" aria-label="字幕设置">
              <div className="watch-pop-head">
                <strong>字幕</strong>
                {subLoading && <Spinner size={14} />}
                <button type="button" className="icon-btn" onClick={() => setSubOpen(false)} aria-label="关闭">
                  <X size={16} />
                </button>
              </div>

              <div className="sub-list">
                <button
                  type="button"
                  className={`sub-item ${activeSubId === 'off' ? 'is-active' : ''}`}
                  onClick={() => chooseSub('off')}
                >
                  <span className="sub-radio">{activeSubId === 'off' ? <Check size={13} /> : null}</span>
                  <span className="sub-name">关闭字幕</span>
                </button>
                {detail.subtitles.map((s) => {
                  const active = activeSubId === s.id;
                  return (
                    <div key={s.id} className={`sub-item-row ${active ? 'is-active' : ''} ${!s.convertible ? 'is-disabled' : ''}`}>
                      <button type="button" className="sub-item" disabled={!s.convertible} onClick={() => chooseSub(s.id)}>
                        <span className="sub-radio">{active ? <Check size={13} /> : null}</span>
                        <span className="sub-name">
                          {s.label}
                          <small>
                            {sourceLabel(s.source)}
                            {s.lang ? ` · ${s.lang}` : ''} · {s.format.toUpperCase()}
                            {!s.convertible ? ' · 图形字幕，网页无法显示' : ''}
                          </small>
                        </span>
                      </button>
                      {s.source === 'uploaded' && (
                        <button type="button" className="icon-btn sub-del" onClick={() => void deleteSub(s)} aria-label="删除上传的字幕">
                          <Trash2 size={15} />
                        </button>
                      )}
                    </div>
                  );
                })}
                {detail.subtitles.length === 0 && <p className="sub-empty">这部影片没有外挂或内嵌字幕，可以在下方上传。</p>}
              </div>

              <div className="sub-size">
                <span>字幕大小</span>
                <div className="sub-size-opts" role="radiogroup" aria-label="字幕大小">
                  {CUE_SIZES.map((c) => (
                    <button
                      key={c.value}
                      type="button"
                      role="radio"
                      aria-checked={cueSize === c.value}
                      className={cueSize === c.value ? 'is-active' : ''}
                      onClick={() => changeCueSize(c.value)}
                    >
                      {c.label}
                    </button>
                  ))}
                </div>
              </div>

              <div className="sub-upload">
                <input
                  ref={fileInputRef}
                  type="file"
                  accept=".srt,.vtt,.ass,.ssa"
                  className="visually-hidden"
                  onChange={(e) => void onFilePicked(e.target.files?.[0])}
                />
                <button type="button" className="btn btn-secondary btn-sm btn-block" onClick={onUploadClick} disabled={uploading}>
                  {uploading ? <Spinner size={14} /> : <Upload size={15} />}
                  {uploading ? '正在上传并转换…' : '上传自定义字幕'}
                </button>
                <small>支持 .srt / .vtt / .ass / .ssa，最大 5 MB，会自动转换为网页字幕并记住选择。</small>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
