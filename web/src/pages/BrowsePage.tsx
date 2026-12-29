import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Navigate, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import {
  AlertCircle,
  ArrowLeft,
  CheckCircle2,
  ChevronRight,
  Clock3,
  Film,
  FolderOpen,
  Play,
  RefreshCw,
  ScanLine,
} from 'lucide-react';
import { api, ApiError } from '../api';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import type { BrowseResponse, LibraryType, MediaItem, ScanStatus } from '../types';
import { LIB_META, formatDuration, formatTime, percentText, speedLabel } from '../lib/format';
import Cover from '../components/Cover';
import { EmptyState, ProgressBar, ProgressRing, Spinner } from '../components/Progress';

function isLib(v: string | undefined): v is LibraryType {
  return v === 'movies' || v === 'series' || v === 'audiobooks';
}

function MovieCard({ item, onOpen }: { item: MediaItem; onOpen: () => void }) {
  const p = item.progress;
  const pct = p && p.duration_ms > 0 ? Math.min(100, (p.position_ms / p.duration_ms) * 100) : 0;
  const done = !!p?.completed;
  const started = !!p && !done && p.position_ms > 3000;
  return (
    <button type="button" className="media-card" onClick={onOpen}>
      <div className="media-thumb">
        <Cover image={item.thumb} library={item.library} title={item.file_name} variant="video" className="media-cover" />
        <span className="thumb-shade" aria-hidden="true" />
        <span className="thumb-play" aria-hidden="true">
          <Play size={22} fill="currentColor" />
        </span>
        {item.duration_ms > 0 && <span className="thumb-duration">{formatTime(item.duration_ms)}</span>}
        {done && (
          <span className="thumb-done">
            <CheckCircle2 size={14} /> 已看完
          </span>
        )}
        {started && (
          <span className="thumb-progress">
            <span style={{ width: `${pct}%` }} />
          </span>
        )}
      </div>
      <div className="media-info">
        <strong className="media-name" title={item.file_name}>
          {item.file_name}
        </strong>
        <div className="media-meta">
          {item.height ? <span>{item.height}p</span> : null}
          {item.container ? <span>{item.container.toUpperCase()}</span> : null}
          <span>{speedLabel(item.play_mode)}</span>
          {started && <span className="meta-accent">已看 {percentText(pct)}</span>}
        </div>
      </div>
    </button>
  );
}

function FolderCard({ lib, folder, onOpen }: { lib: LibraryType; folder: BrowseResponse['folders'][number]; onOpen: () => void }) {
  const meta = LIB_META[lib];
  const prog = folder.progress;
  const pct = prog?.percent || 0;
  const finished = !!prog && pct >= 99.9;
  return (
    <button type="button" className={`folder-card ${folder.is_playlist ? 'is-playlist' : ''}`} onClick={onOpen}>
      <div className="folder-art">
        <Cover image={folder.cover} library={lib} title={folder.name} variant="folder" className="folder-cover" />
        {folder.is_playlist && prog && (
          <span className="folder-ring">
            <ProgressRing value={pct} size={46} stroke={4} label={finished ? <CheckCircle2 size={16} /> : `${Math.round(pct)}%`} />
          </span>
        )}
        {folder.is_playlist && finished && <span className="folder-done">已播完</span>}
      </div>
      <div className="folder-info">
        <strong title={folder.name}>{folder.name}</strong>
        {folder.is_playlist ? (
          <>
            <small>
              {folder.total_count} {meta.unit} · {formatDuration(folder.duration_ms)}
            </small>
            {prog ? (
              <div className="folder-progress">
                <ProgressBar value={pct} />
                <span>
                  第 {prog.track_index}/{prog.track_count} {meta.unit} · {percentText(pct)}
                </span>
              </div>
            ) : (
              <div className="folder-progress">
                <ProgressBar value={0} />
                <span>未开始</span>
              </div>
            )}
          </>
        ) : (
          <small>
            {folder.total_count} 项 · {formatDuration(folder.duration_ms)}
          </small>
        )}
      </div>
    </button>
  );
}

export default function BrowsePage() {
  const params = useParams();
  const [search] = useSearchParams();
  const navigate = useNavigate();
  const { user } = useAuth();
  const { toast } = useToast();
  const isAdmin = user?.role === 'admin';

  const lib = isLib(params.library) ? params.library : null;
  const path = (search.get('path') || '').replace(/^\/+|\/+$/g, '');

  const [data, setData] = useState<BrowseResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [scan, setScan] = useState<ScanStatus | null>(null);
  const [starting, setStarting] = useState(false);
  const pollRef = useRef<number | null>(null);

  const load = useCallback(
    async (silent = false) => {
      if (!lib) return;
      if (!silent) setLoading(true);
      try {
        const res = await api<BrowseResponse>(`/browse?library=${encodeURIComponent(lib)}&path=${encodeURIComponent(path)}`);
        setData(res);
        setError('');
      } catch (e) {
        if (!silent) {
          setData(null);
          setError(e instanceof ApiError ? e.message : '加载失败，请重试');
        }
      } finally {
        if (!silent) setLoading(false);
      }
    },
    [lib, path],
  );

  useEffect(() => {
    setData(null);
    void load();
  }, [load]);

  // Reflect an already-running scan (e.g. started from the home page).
  useEffect(() => {
    if (!lib) return;
    let alive = true;
    api<ScanStatus>('/scan/status')
      .then((st) => {
        if (alive && st.running && (st.library === lib || st.library === 'all')) setScan(st);
      })
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, [lib]);

  const scanning = !!scan?.running && (scan.library === lib || scan.library === 'all' || scan.library === '');

  useEffect(() => {
    if (!scanning) return;
    let stopped = false;
    const tick = async () => {
      try {
        const st = await api<ScanStatus>('/scan/status');
        if (stopped) return;
        if (!st.running) {
          setScan(null);
          void load(true);
          toast('扫描完成，列表已更新', 'success');
          return;
        }
        setScan(st);
      } catch {
        /* keep polling */
      }
      if (!stopped) pollRef.current = window.setTimeout(tick, 1500);
    };
    pollRef.current = window.setTimeout(tick, 1200);
    return () => {
      stopped = true;
      if (pollRef.current) window.clearTimeout(pollRef.current);
    };
  }, [scanning, load, toast]);

  const startScan = async () => {
    if (!lib || starting) return;
    setStarting(true);
    try {
      const st = await api<ScanStatus>('/scan', { body: { library: lib } });
      setScan(st);
      toast(`已开始扫描「${LIB_META[lib].label}」`, 'success');
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '无法开始扫描', 'error');
    } finally {
      setStarting(false);
    }
  };

  const meta = lib ? LIB_META[lib] : null;

  const scanProgressText = useMemo(() => {
    if (!scan?.running) return '';
    if (scan.phase === 'walking') return '正在整理文件夹…';
    if (scan.phase === 'processing') {
      return scan.total > 0 ? `正在解析 ${scan.done}/${scan.total}` : '正在解析媒体…';
    }
    return '正在扫描…';
  }, [scan]);

  if (!lib || !meta) return <Navigate to="/" replace />;

  if (loading && !data) {
    return (
      <div className="page">
        <div className="page-loading">
          <Spinner size={22} /> 正在读取文件夹…
        </div>
      </div>
    );
  }

  if (error || !data) {
    return (
      <div className="page">
        <EmptyState
          icon={<AlertCircle size={26} />}
          title="无法打开这个文件夹"
          desc={error || '文件夹不存在'}
          action={
            <div className="row gap-8">
              <button className="btn btn-secondary" onClick={() => navigate(`/browse/${lib}`)}>
                <ArrowLeft size={16} /> 返回{LIB_META[lib].label}首页
              </button>
              <button className="btn btn-primary" onClick={() => void load()}>
                <RefreshCw size={16} /> 重试
              </button>
            </div>
          }
        />
      </div>
    );
  }

  const { folder, crumbs, folders, items } = data;

  // A folder that directly contains episodes / audio is a playlist: open it there.
  if (folder.is_playlist && lib !== 'movies' && folders.length === 0) {
    return <Navigate to={`/playlist/${lib}?path=${encodeURIComponent(path)}`} replace />;
  }

  const parentTo = crumbs.length >= 2 ? (crumbs[crumbs.length - 2].path ? `/browse/${lib}?path=${encodeURIComponent(crumbs[crumbs.length - 2].path)}` : `/browse/${lib}`) : `/browse/${lib}`;
  const playlistBanner = folder.is_playlist && lib !== 'movies' && folders.length > 0;
  const isEmpty = folders.length === 0 && items.length === 0 && !playlistBanner;

  return (
    <div className="page">
      <nav className="crumbs" aria-label="路径">
        <button
          type="button"
          className="crumbs-back"
          onClick={() => (path ? navigate(parentTo) : undefined)}
          style={{ visibility: path ? 'visible' : 'hidden' }}
          aria-label="返回上一级"
        >
          <ArrowLeft size={18} />
        </button>
        <div className="crumbs-list">
          {crumbs.map((c, i) => {
            const last = i === crumbs.length - 1;
            const to = c.path ? `/browse/${lib}?path=${encodeURIComponent(c.path)}` : `/browse/${lib}`;
            return (
              <span key={`${c.path}-${i}`} className="crumb">
                {last ? (
                  <span className="crumb-current">{c.name}</span>
                ) : (
                  <>
                    <button type="button" className="crumb-link" onClick={() => navigate(to)}>
                      {c.name}
                    </button>
                    <ChevronRight size={14} className="crumb-sep" />
                  </>
                )}
              </span>
            );
          })}
        </div>
        {isAdmin && (
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => void startScan()} disabled={scanning || starting}>
            {scanning || starting ? <Spinner size={14} /> : <ScanLine size={15} />}
            {scanning ? '扫描中' : '扫描此库'}
          </button>
        )}
      </nav>

      <header className="page-head">
        <div>
          <h1>{path === '' ? meta.label : folder.name}</h1>
          <p className="page-sub">
            {path === '' ? (
              folder.total_count > 0 ? (
                <>
                  共 {folder.total_count} {meta.unit}
                  {folder.duration_ms > 0 ? ` · ${formatDuration(folder.duration_ms)}` : ''}
                </>
              ) : (
                '按文件夹整理，点开即可浏览'
              )
            ) : (
              <>
                {folders.length > 0 ? `${folders.length} 个文件夹` : ''}
                {folders.length > 0 && items.length > 0 ? ' · ' : ''}
                {items.length > 0 ? `${items.length} ${lib === 'movies' ? '部影片' : '个文件'}` : ''}
                {folders.length === 0 && items.length === 0 && !playlistBanner ? '空文件夹' : ''}
              </>
            )}
          </p>
        </div>
      </header>

      {scanning && (
        <div className="scan-strip" aria-live="polite">
          <Spinner size={16} />
          <div className="scan-strip-body">
            <strong>{scanProgressText}</strong>
            {scan?.current ? <small>{scan.current}</small> : null}
            <ProgressBar
              value={scan?.phase === 'processing' && scan.total > 0 ? (scan.done / scan.total) * 100 : 8}
              className={scan?.phase !== 'processing' || !scan.total ? 'is-indeterminate' : ''}
            />
          </div>
        </div>
      )}

      {playlistBanner && (
        <button
          type="button"
          className="playlist-banner"
          onClick={() => navigate(`/playlist/${lib}?path=${encodeURIComponent(path)}`)}
        >
          <span className="playlist-banner-icon">
            <Play size={20} fill="currentColor" />
          </span>
          <span className="playlist-banner-text">
            <strong>这个文件夹本身就是一个播放列表</strong>
            <small>
              共 {folder.total_count} {meta.unit} · {formatDuration(folder.duration_ms)}
              {folder.progress ? ` · 已播放 ${percentText(folder.progress.percent)}` : ''}
            </small>
          </span>
          <ChevronRight size={18} />
        </button>
      )}

      {folders.length > 0 && (
        <section className="section">
          <div className="folder-grid">
            {folders.map((f) => (
              <FolderCard
                key={f.path}
                lib={lib}
                folder={f}
                onOpen={() =>
                  f.is_playlist && lib !== 'movies'
                    ? navigate(`/playlist/${lib}?path=${encodeURIComponent(f.path)}`)
                    : navigate(`/browse/${lib}?path=${encodeURIComponent(f.path)}`)
                }
              />
            ))}
          </div>
        </section>
      )}

      {!playlistBanner && items.length > 0 && (
        <section className="section">
          <div className="media-grid">
            {items.map((it) => (
              <MovieCard key={it.id} item={it} onOpen={() => navigate(`/watch/${it.id}`)} />
            ))}
          </div>
        </section>
      )}

      {isEmpty && (
        <EmptyState
          icon={path === '' ? <ScanLine size={26} /> : <FolderOpen size={26} />}
          title={path === '' ? `「${meta.label}」里还没有可显示的内容` : '这个文件夹是空的'}
          desc={
            path === ''
              ? isAdmin
                ? '如果媒体文件已经放进资源库目录，点击下方按钮扫描一次。Vega 不会自动读取机械盘。'
                : '管理员还没有扫描媒体库，或者目录里还没有文件。'
              : '里面没有媒体文件，也没有子文件夹。'
          }
          action={
            path === '' ? (
              isAdmin ? (
                <button type="button" className="btn btn-primary" onClick={() => void startScan()} disabled={scanning || starting}>
                  {scanning || starting ? <Spinner size={16} /> : <ScanLine size={16} />} 立即扫描{meta.label}
                </button>
              ) : undefined
            ) : (
              <button type="button" className="btn btn-secondary" onClick={() => navigate(crumbs.length >= 2 ? `/browse/${lib}?path=${encodeURIComponent(crumbs[crumbs.length - 2].path)}` : `/browse/${lib}`)}>
                <ArrowLeft size={16} /> 返回上一级
              </button>
            )
          }
        />
      )}

      {path === '' && folder.total_count > 0 && (
        <div className="page-foot">
          <Clock3 size={13} /> 提示：{lib === 'movies' ? '点击任意影片继续观看' : '点击播放列表查看全部内容与进度'}
          <Film size={13} style={{ opacity: 0 }} />
        </div>
      )}
    </div>
  );
}
