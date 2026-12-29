import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { api, ApiError } from '../api';
import { SPEEDS } from '../lib/format';
import type { LibraryType, MediaItem, PlayInfo } from '../types';

export interface PlaylistRef {
  library: LibraryType;
  path: string;
  name: string;
  cover?: string;
}

interface PlayerCtx {
  queue: MediaItem[];
  index: number;
  playlist: PlaylistRef | null;
  current: MediaItem | null;
  playing: boolean;
  buffering: boolean;
  preparing: PlayInfo | null;
  currentTimeMs: number;
  durationMs: number;
  speed: number;
  expanded: boolean;
  error: string | null;
  active: boolean;
  hasPrev: boolean;
  hasNext: boolean;
  playQueue: (playlist: PlaylistRef, tracks: MediaItem[], startIndex: number, fromStart?: boolean) => void;
  toggle: () => void;
  playIndex: (i: number) => void;
  next: () => void;
  prev: () => void;
  seek: (ms: number) => void;
  setSpeed: (rate: number) => void;
  setExpanded: (v: boolean) => void;
  stop: () => void;
  retry: () => void;
}

const Ctx = createContext<PlayerCtx | null>(null);
const SPEED_KEY = 'vega.speed';

function readSpeed(): number {
  try {
    const v = Number(localStorage.getItem(SPEED_KEY));
    if ((SPEEDS as readonly number[]).includes(v)) return v;
  } catch {
    /* ignore */
  }
  return 1;
}

const sleep = (ms: number) => new Promise<void>((r) => window.setTimeout(r, ms));

export function PlayerProvider({ children }: { children: ReactNode }) {
  const [queue, setQueue] = useState<MediaItem[]>([]);
  const [index, setIndex] = useState(0);
  const [playlist, setPlaylist] = useState<PlaylistRef | null>(null);
  const [current, setCurrent] = useState<MediaItem | null>(null);
  const [playing, setPlaying] = useState(false);
  const [buffering, setBuffering] = useState(false);
  const [preparing, setPreparing] = useState<PlayInfo | null>(null);
  const [currentTimeMs, setCurrentTimeMs] = useState(0);
  const [durationMs, setDurationMs] = useState(0);
  const [speed, setSpeedState] = useState<number>(readSpeed);
  const [expanded, setExpanded] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const audioRef = useRef<HTMLAudioElement | null>(null);
  const queueRef = useRef<MediaItem[]>([]);
  const indexRef = useRef(0);
  const speedRef = useRef(speed);
  const loadedRef = useRef<{ id: number; durationMs: number } | null>(null);
  const appliedRef = useRef(false);
  const startedRef = useRef(false);
  const endedRef = useRef(false);
  const pendingResumeRef = useRef(0);
  const genRef = useRef(0);
  const lastSaveRef = useRef({ at: 0, pos: 0 });
  const retryTimerRef = useRef<number | null>(null);
  const playlistRef = useRef<PlaylistRef | null>(null);
  const fromStartRef = useRef(false);
  // Latest progress of tracks played in this session, so going back to a
  // previous track resumes where the listener actually stopped instead of
  // using the stale snapshot the queue was created with.
  const progressMapRef = useRef<Record<number, { position_ms: number; duration_ms: number; completed: boolean }>>({});

  useEffect(() => {
    queueRef.current = queue;
  }, [queue]);
  useEffect(() => {
    indexRef.current = index;
  }, [index]);
  useEffect(() => {
    playlistRef.current = playlist;
  }, [playlist]);
  useEffect(() => {
    speedRef.current = speed;
  }, [speed]);

  const saveProgress = useCallback((completed: boolean, keepalive = false) => {
    const ld = loadedRef.current;
    const a = audioRef.current;
    if (!ld || !a) return;
    if (!completed && (!appliedRef.current || !startedRef.current)) return;
    const rawDur = isFinite(a.duration) && a.duration > 0 ? a.duration * 1000 : ld.durationMs || 0;
    const dur = Math.round(rawDur);
    let pos = Math.round((isFinite(a.currentTime) ? a.currentTime : 0) * 1000);
    if (completed) pos = Math.max(pos, dur);
    if (dur > 0) pos = Math.min(pos, dur);
    lastSaveRef.current = { at: Date.now(), pos };
    progressMapRef.current[ld.id] = { position_ms: Math.max(0, pos), duration_ms: dur, completed };
    const body = { position_ms: Math.max(0, pos), duration_ms: dur, completed };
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
        // Autosave failed (network blip / server busy): retry shortly with the
        // latest position so a single failed write never loses progress.
        if (retryTimerRef.current) return;
        const id = ld.id;
        retryTimerRef.current = window.setTimeout(() => {
          retryTimerRef.current = null;
          if (loadedRef.current?.id === id && !endedRef.current) saveRef.current(false, false);
        }, 1200);
      });
    }
  }, []);
  const saveRef = useRef(saveProgress);
  saveRef.current = saveProgress;

  const loadTrack = useCallback(
    (i: number, autoplay: boolean) => {
      const q = queueRef.current;
      if (i < 0 || i >= q.length) return;
      const a = audioRef.current;
      if (!a) return;
      // Flush the outgoing track unless it already ended (and was saved as completed).
      if (loadedRef.current && !endedRef.current) saveProgress(false);
      loadedRef.current = null;
      genRef.current++;
      const gen = genRef.current;
      a.pause();

      const track = q[i];
      const p = progressMapRef.current[track.id] || track.progress;
      const dur = p?.duration_ms || track.duration_ms || 0;
      const forceStart = fromStartRef.current;
      fromStartRef.current = false;
      let resume = 0;
      if (!forceStart && p && !p.completed && p.position_ms > 3000 && (!dur || p.position_ms < dur - 5000)) {
        resume = p.position_ms;
      }
      pendingResumeRef.current = resume;
      appliedRef.current = false;
      startedRef.current = false;
      endedRef.current = false;
      lastSaveRef.current = { at: 0, pos: 0 };

      setIndex(i);
      indexRef.current = i;
      setCurrent(track);
      setError(null);
      setPreparing(null);
      setBuffering(true);
      setPlaying(false);
      setCurrentTimeMs(resume);
      setDurationMs(dur);

      const fail = (msg: string) => {
        if (gen !== genRef.current) return;
        setError(msg);
        setBuffering(false);
        setPreparing(null);
        setPlaying(false);
      };

      const attach = (info: PlayInfo) => {
        if (gen !== genRef.current) return;
        loadedRef.current = { id: track.id, durationMs: track.duration_ms || 0 };
        setPreparing(null);
        a.src = info.stream_url;
        // load() resets playbackRate to defaultPlaybackRate; set the
        // remembered speed again after load() so it actually takes effect.
        a.defaultPlaybackRate = speedRef.current;
        a.load();
        a.playbackRate = speedRef.current;
        if (autoplay) {
          const pr = a.play();
          if (pr) {
            pr.catch((err: DOMException) => {
              if (gen !== genRef.current) return;
              if (err && (err.name === 'AbortError' || err.name === 'NotAllowedError')) {
                setBuffering(false);
                setPlaying(false);
                if (err.name === 'NotAllowedError') setError('浏览器阻止了自动播放，请点击播放按钮');
                return;
              }
              fail('播放失败：' + (err?.message || '未知错误'));
            });
          }
        } else {
          setBuffering(false);
        }
      };

      void (async () => {
        try {
          let info = await api<PlayInfo>(`/media/${track.id}/prepare`, { method: 'POST', body: {} });
          while (gen === genRef.current) {
            if (info.status === 'ready') {
              attach(info);
              return;
            }
            if (info.status === 'error') {
              fail(info.message || '音频准备失败');
              return;
            }
            setPreparing(info);
            await sleep(700);
            if (gen !== genRef.current) return;
            info = await api<PlayInfo>(`/media/${track.id}/prepare`, { method: 'GET' });
          }
        } catch (e) {
          fail(e instanceof ApiError ? e.message : '音频准备失败，请重试');
        }
      })();
    },
    [saveProgress],
  );

  // Create the single audio element and bind its events.
  useEffect(() => {
    const a = new Audio();
    a.preload = 'auto';
    audioRef.current = a;

    const onLoadedMetadata = () => {
      if (!loadedRef.current) return;
      const d = isFinite(a.duration) && a.duration > 0 ? a.duration * 1000 : loadedRef.current.durationMs || 0;
      setDurationMs(d);
      if (!appliedRef.current) {
        const r = pendingResumeRef.current;
        if (r > 0) {
          const maxT = isFinite(a.duration) && a.duration > 0 ? Math.max(0, a.duration - 0.3) : r / 1000;
          try {
            a.currentTime = Math.min(r / 1000, maxT);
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
      const ms = a.currentTime * 1000;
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
    const onPlay = () => {
      if (!loadedRef.current) return;
      startedRef.current = true;
      // Playing again after the track ended (replay) must resume autosaving.
      endedRef.current = false;
      setPlaying(true);
      setError(null);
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
      saveProgress(true);
      setPlaying(false);
      const q = queueRef.current;
      if (indexRef.current < q.length - 1) {
        loadTrack(indexRef.current + 1, true);
      } else {
        setBuffering(false);
      }
    };
    const onError = () => {
      if (!loadedRef.current) return;
      setError('音频加载失败，请检查文件是否存在后重试');
      setBuffering(false);
      setPlaying(false);
    };

    a.addEventListener('loadedmetadata', onLoadedMetadata);
    a.addEventListener('timeupdate', onTimeUpdate);
    a.addEventListener('play', onPlay);
    a.addEventListener('pause', onPause);
    a.addEventListener('playing', onPlaying);
    a.addEventListener('canplay', onCanPlay);
    a.addEventListener('waiting', onWaiting);
    a.addEventListener('ended', onEnded);
    a.addEventListener('error', onError);

    return () => {
      a.removeEventListener('loadedmetadata', onLoadedMetadata);
      a.removeEventListener('timeupdate', onTimeUpdate);
      a.removeEventListener('play', onPlay);
      a.removeEventListener('pause', onPause);
      a.removeEventListener('playing', onPlaying);
      a.removeEventListener('canplay', onCanPlay);
      a.removeEventListener('waiting', onWaiting);
      a.removeEventListener('ended', onEnded);
      a.removeEventListener('error', onError);
      genRef.current++;
      loadedRef.current = null;
      a.pause();
      a.removeAttribute('src');
      a.load();
    };
  }, [loadTrack, saveProgress]);

  // Persist progress when the page is hidden or closed: this is what makes
  // "退出即丢进度" impossible even on mobile browsers.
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

  // OS media controls (lock screen / notification shade).
  useEffect(() => {
    if (!('mediaSession' in navigator) || !current) return;
    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: current.title,
        album: playlist?.name || 'Vega',
        artist: playlist?.library === 'audiobooks' ? '有声书' : '剧集',
        artwork: [],
      });
    } catch {
      /* ignore */
    }
  }, [current, playlist]);


  const playQueue = useCallback(
    (pl: PlaylistRef, tracks: MediaItem[], startIndex: number, fromStart = false) => {
      if (!tracks.length) return;
      const i = Math.max(0, Math.min(tracks.length - 1, startIndex));
      queueRef.current = tracks;
      setQueue(tracks);
      playlistRef.current = pl;
      setPlaylist(pl);
      fromStartRef.current = fromStart;
      loadTrack(i, true);
    },
    [loadTrack],
  );

  const toggle = useCallback(() => {
    const a = audioRef.current;
    if (!a || !loadedRef.current) return;
    if (a.paused) {
      const pr = a.play();
      if (pr) {
        pr.catch((err: DOMException) => {
          if (err && err.name !== 'AbortError') setError('播放失败，请重试');
        });
      }
    } else {
      a.pause();
    }
  }, []);

  const playIndex = useCallback(
    (i: number) => {
      const q = queueRef.current;
      if (i < 0 || i >= q.length) return;
      loadTrack(i, true);
    },
    [loadTrack],
  );

  const next = useCallback(() => {
    const q = queueRef.current;
    if (indexRef.current < q.length - 1) loadTrack(indexRef.current + 1, true);
  }, [loadTrack]);

  const prev = useCallback(() => {
    const a = audioRef.current;
    if (indexRef.current > 0) {
      loadTrack(indexRef.current - 1, true);
    } else if (a && loadedRef.current) {
      a.currentTime = 0;
      setCurrentTimeMs(0);
    }
  }, [loadTrack]);

  const seek = useCallback(
    (ms: number) => {
      const a = audioRef.current;
      if (!a || !loadedRef.current) return;
      const maxMs = (isFinite(a.duration) && a.duration > 0 ? a.duration * 1000 : durationMs) - 50;
      const t = Math.max(0, Math.min(Math.max(0, maxMs), ms));
      try {
        a.currentTime = t / 1000;
      } catch {
        /* ignore */
      }
      setCurrentTimeMs(t);
      if (appliedRef.current) {
        startedRef.current = true;
        saveProgress(false);
      }
    },
    [durationMs, saveProgress],
  );

  const setSpeed = useCallback((rate: number) => {
    const r = (SPEEDS as readonly number[]).includes(rate) ? rate : 1;
    setSpeedState(r);
    speedRef.current = r;
    if (audioRef.current) {
      try {
        audioRef.current.playbackRate = r;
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

  const stop = useCallback(() => {
    if (loadedRef.current && !endedRef.current) saveProgress(false);
    if (retryTimerRef.current) {
      window.clearTimeout(retryTimerRef.current);
      retryTimerRef.current = null;
    }
    genRef.current++;
    loadedRef.current = null;
    const a = audioRef.current;
    if (a) {
      a.pause();
      a.removeAttribute('src');
      a.load();
    }
    queueRef.current = [];
    progressMapRef.current = {};
    setQueue([]);
    setIndex(0);
    setPlaylist(null);
    setCurrent(null);
    setPlaying(false);
    setBuffering(false);
    setPreparing(null);
    setCurrentTimeMs(0);
    setDurationMs(0);
    setExpanded(false);
    setError(null);
  }, [saveProgress]);

  const retry = useCallback(() => {
    if (queueRef.current.length) loadTrack(indexRef.current, true);
  }, [loadTrack]);

  useEffect(() => {
    if (!('mediaSession' in navigator)) return;
    const ms = navigator.mediaSession;
    const set = (action: MediaSessionAction, handler: MediaSessionActionHandler | null) => {
      try {
        ms.setActionHandler(action, handler);
      } catch {
        /* unsupported action on this browser */
      }
    };
    set('play', () => {
      const a = audioRef.current;
      if (a && loadedRef.current && a.paused) void a.play().catch(() => undefined);
    });
    set('pause', () => audioRef.current?.pause());
    set('nexttrack', () => {
      const q = queueRef.current;
      if (indexRef.current < q.length - 1) loadTrack(indexRef.current + 1, true);
    });
    set('previoustrack', () => {
      if (indexRef.current > 0) loadTrack(indexRef.current - 1, true);
    });
    set('seekto', (d) => {
      if (typeof d.seekTime === 'number') seek(d.seekTime * 1000);
    });
    return () => {
      for (const action of ['play', 'pause', 'nexttrack', 'previoustrack', 'seekto'] as MediaSessionAction[]) set(action, null);
    };
  }, [loadTrack, seek]);

  const value = useMemo<PlayerCtx>(
    () => ({
      queue,
      index,
      playlist,
      current,
      playing,
      buffering,
      preparing,
      currentTimeMs,
      durationMs,
      speed,
      expanded,
      error,
      active: !!current,
      hasPrev: index > 0,
      hasNext: index < queue.length - 1,
      playQueue,
      toggle,
      playIndex,
      next,
      prev,
      seek,
      setSpeed,
      setExpanded,
      stop,
      retry,
    }),
    [
      queue, index, playlist, current, playing, buffering, preparing, currentTimeMs, durationMs, speed, expanded, error,
      playQueue, toggle, playIndex, next, prev, seek, setSpeed, stop, retry,
    ],
  );

  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function usePlayer(): PlayerCtx {
  const v = useContext(Ctx);
  if (!v) throw new Error('usePlayer must be used inside PlayerProvider');
  return v;
}
