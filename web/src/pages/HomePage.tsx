import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  AlertCircle,
  ArrowRight,
  BookOpen,
  CheckCircle2,
  Clock3,
  Compass,
  Film,
  FolderCog,
  HardDriveDownload,
  Headphones,
  Play,
  RefreshCw,
  ScanLine,
  Tv,
} from 'lucide-react';
import { api, ApiError } from '../api';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import type { ContinueItem, HomeLibrary, HomeResponse, LibraryType, ScanStatus } from '../types';
import { formatClock, formatDuration, formatTime, greeting, percentText } from '../lib/format';
import Cover from '../components/Cover';
import RoamDialog from '../components/RoamDialog';
import { EmptyState, ProgressBar, Spinner } from '../components/Progress';

const LIB_ICON: Record<string, typeof Film> = { movies: Film, series: Tv, audiobooks: Headphones };

/** Continue-watching modules: one per library, always in this order. */
const CONT_GROUPS: { lib: LibraryType; title: string; icon: typeof Film }[] = [
  { lib: 'movies', title: '继续观看 · 电影', icon: Film },
  { lib: 'series', title: '继续观看 · 剧集', icon: Tv },
  { lib: 'audiobooks', title: '继续收听 · 有声书', icon: Headphones },
];

function libStats(lib: HomeLibrary): string {
  if (!lib.enabled) return '未配置目录';
  if (lib.type === 'movies') {
    return lib.item_count > 0 ? `${lib.item_count} 部影片 · ${formatDuration(lib.duration_ms)}` : '还没有影片';
  }
  if (lib.item_count === 0) return lib.type === 'audiobooks' ? '还没有有声书' : '还没有剧集';
  if (lib.type === 'audiobooks') {
    return `${lib.playlist_count} 本书 · ${lib.item_count} 集 · ${formatDuration(lib.duration_ms)}`;
  }
  return `${lib.playlist_count} 个播放列表 · ${lib.item_count} 集 · ${formatDuration(lib.duration_ms)}`;
}

export default function HomePage() {
  const { user } = useAuth();
  const { toast } = useToast();
  const navigate = useNavigate();
  const [data, setData] = useState<HomeResponse | null>(null);
  const [scan, setScan] = useState<ScanStatus | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [starting, setStarting] = useState<string | null>(null);
  const [roamOpen, setRoamOpen] = useState(false);
  const timerRef = useRef<number | null>(null);

  const isAdmin = user?.role === 'admin';

  const load = useCallback(async (silent = false) => {
    if (!silent) setLoading(true);
    try {
      const res = await api<HomeResponse>('/home');
      setData(res);
      setScan(res.scan);
      setError('');
    } catch (e) {
      if (!silent) setError(e instanceof ApiError ? e.message : '加载失败，请重试');
    } finally {
      if (!silent) setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  // Poll scan status while a scan is running; refresh home when it finishes.
  const running = !!scan?.running;
  useEffect(() => {
    if (!running) return;
    let stopped = false;
    const tick = async () => {
      try {
        const st = await api<ScanStatus>('/scan/status');
        if (stopped) return;
        setScan(st);
        if (!st.running) {
          void load(true);
          return;
        }
      } catch {
        /* keep polling */
      }
      if (!stopped) timerRef.current = window.setTimeout(tick, 1500);
    };
    timerRef.current = window.setTimeout(tick, 1200);
    return () => {
      stopped = true;
      if (timerRef.current) window.clearTimeout(timerRef.current);
    };
  }, [running, load]);

  const startScan = async (library: string) => {
    setStarting(library);
    try {
      const st = await api<ScanStatus>('/scan', { body: { library } });
      setScan(st);
      toast('已开始扫描，只读取你配置的资源库目录', 'success');
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '无法开始扫描', 'error');
    } finally {
      setStarting(null);
    }
  };

  if (loading && !data) {
    return (
      <div className="page">
        <div className="page-loading">
          <Spinner size={22} /> 正在加载…
        </div>
      </div>
    );
  }

  if (error && !data) {
    return (
      <div className="page">
        <EmptyState
          icon={<AlertCircle size={26} />}
          title="加载失败"
          desc={error}
          action={
            <button className="btn btn-primary" onClick={() => void load()}>
              <RefreshCw size={16} /> 重试
            </button>
          }
        />
      </div>
    );
  }

  if (!data) return null;

  const libs = data.libraries;
  const anyEnabled = libs.some((l) => l.enabled);
  const anyItems = libs.some((l) => l.item_count > 0);
  const needsScanLibs = libs.filter((l) => l.enabled && l.needs_scan);
  const name = (user?.display_name || user?.username || '').trim();
  // Prefer the server-side split; fall back to grouping the flat list so the
  // page still works against an older server.
  const contByLib = Object.fromEntries(
    CONT_GROUPS.map((g) => {
      const list: ContinueItem[] = data.continue_by_library?.[g.lib] ?? data.continue.filter((it) => it.library === g.lib);
      return [g.lib, list];
    }),
  ) as Record<LibraryType, ContinueItem[]>;
  const hasContinue = CONT_GROUPS.some((g) => contByLib[g.lib].length > 0);

  const scanLabel = () => {
    if (!scan) return '';
    const libLabel = libs.find((l) => l.type === scan.library)?.label || (scan.library === 'all' ? '全部资源库' : scan.library);
    if (scan.phase === 'walking') return `正在整理「${libLabel}」的文件夹…`;
    if (scan.phase === 'processing') {
      return `正在解析「${libLabel}」${scan.total > 0 ? ` ${scan.done}/${scan.total}` : ''}`;
    }
    return '正在扫描…';
  };

  return (
    <div className="page">
      <header className="home-head">
        <div className="home-top">
          <div>
            <h1>
              {greeting()}
              {name ? `，${name}` : ''}
            </h1>
            <p className="page-sub">电影、剧集、有声书分开显示，接着上次的进度继续；进度会自动保存到这台 NAS。</p>
          </div>
          {anyEnabled && anyItems && (
            <button type="button" className="btn btn-secondary roam-trigger" onClick={() => setRoamOpen(true)}>
              <Compass size={17} /> 漫游
            </button>
          )}
        </div>
      </header>

      {scan?.running && (
        <section className="banner banner-scan" aria-live="polite">
          <div className="banner-row">
            <span className="banner-icon">
              <ScanLine size={20} />
            </span>
            <div className="banner-text">
              <strong>{scanLabel()}</strong>
              <small>{scan.current ? `当前：${scan.current}` : '机械盘只在扫描时读取，请耐心等待'}</small>
            </div>
            <span className="banner-pct">
              {scan.phase === 'processing' && scan.total > 0 ? `${Math.round((scan.done / scan.total) * 100)}%` : <Spinner size={18} />}
            </span>
          </div>
          <ProgressBar value={scan.phase === 'processing' && scan.total > 0 ? (scan.done / scan.total) * 100 : 8} className={scan.phase !== 'processing' || scan.total === 0 ? 'is-indeterminate' : ''} />
        </section>
      )}

      {!scan?.running && needsScanLibs.length > 0 && isAdmin && (
        <section className="banner banner-warn">
          <div className="banner-row">
            <span className="banner-icon">
              <RefreshCw size={20} />
            </span>
            <div className="banner-text">
              <strong>资源库目录有变更，需要重新扫描后才会生效</strong>
              <small>{needsScanLibs.map((l) => l.label).join('、')}</small>
            </div>
            <div className="banner-actions">
              {needsScanLibs.map((l) => (
                <button key={l.type} className="btn btn-secondary btn-sm" disabled={starting !== null} onClick={() => void startScan(l.type)}>
                  {starting === l.type ? <Spinner size={14} /> : <ScanLine size={15} />} 扫描{l.label}
                </button>
              ))}
            </div>
          </div>
        </section>
      )}

      {!anyEnabled ? (
        <section className="card onboarding">
          <EmptyState
            icon={<FolderCog size={28} />}
            title="先为 Vega 指定媒体目录"
            desc={
              isAdmin
                ? '电影、剧集、有声书三个资源库各自独立设置。添加 NAS 上的文件夹后手动扫描一次即可。'
                : '管理员还没有配置资源库目录，请稍后再来看看。'
            }
            action={
              isAdmin ? (
                <button className="btn btn-primary" onClick={() => navigate('/settings?tab=library')}>
                  <FolderCog size={16} /> 去设置资源库
                </button>
              ) : undefined
            }
          />
        </section>
      ) : (
        <>
          {hasContinue &&
            CONT_GROUPS.map((g) => {
              const items = contByLib[g.lib];
              if (items.length === 0) return null;
              const GroupIcon = g.icon;
              return (
                <section key={g.lib} className="section cont-section" data-library={g.lib}>
                  <div className="section-head">
                    <h2>
                      <span className="cont-head-icon">
                        <GroupIcon size={16} />
                      </span>
                      {g.title}
                    </h2>
                    <span className="section-note">{items.length} 个进行中</span>
                  </div>
                  <div className="cont-grid">
                    {items.map((it) => {
                      const open = () => {
                        if (it.kind === 'movie') navigate(`/watch/${it.media_id}`);
                        else navigate(`/playlist/${it.library}?path=${encodeURIComponent(it.folder_path)}`);
                      };
                      return (
                        <button key={`${it.kind}-${it.library}-${it.media_id}`} type="button" className="cont-card" onClick={open}>
                          <Cover
                            image={it.cover}
                            library={it.library}
                            title={it.title}
                            variant={it.kind === 'movie' ? 'video' : 'folder'}
                            className="cont-cover"
                          />
                          <div className="cont-body">
                            <div className="cont-top">
                              <strong className="cont-title">{it.title}</strong>
                              <span className="cont-go">
                                <Play size={15} fill="currentColor" />
                              </span>
                            </div>
                            <p className="cont-sub">
                              {it.kind === 'playlist' ? (
                                <>
                                  {it.subtitle}
                                  {it.track_count ? ` / 共 ${it.track_count} 集` : ''}
                                </>
                              ) : (
                                <>
                                  已看 {formatTime(it.position_ms)} · 共 {formatTime(it.duration_ms)}
                                </>
                              )}
                            </p>
                            <div className="cont-progress">
                              <ProgressBar value={it.percent} />
                              <span>{percentText(it.percent)}</span>
                            </div>
                            <small className="cont-time">
                              <Clock3 size={12} /> {formatClock(it.updated_at)}
                            </small>
                          </div>
                        </button>
                      );
                    })}
                  </div>
                </section>
              );
            })}

          <section className="section">
            <div className="section-head">
              <h2>我的资源库</h2>
              {isAdmin && anyItems && (
                <span className="section-note">机械盘只在你点击扫描时才会读取</span>
              )}
            </div>
            <div className="lib-grid">
              {libs.map((lib) => {
                const Icon = LIB_ICON[lib.type] || Film;
                const open = () => {
                  if (lib.enabled) navigate(`/browse/${lib.type}`);
                  else if (isAdmin) navigate('/settings?tab=library');
                };
                const covers = lib.covers.slice(0, 3);
                return (
                  <button
                    key={lib.type}
                    type="button"
                    className={`lib-card lib-${lib.type} ${!lib.enabled ? 'is-disabled' : ''}`}
                    onClick={open}
                  >
                    <div className="lib-card-art">
                      {covers.length > 0 ? (
                        covers.map((c, i) => (
                          <Cover key={c} image={c} library={lib.type} title={`${lib.type}${i}`} className={`lib-stack-cover stack-${i} stack-n${covers.length}`} />
                        ))
                      ) : (
                        <>
                          <Cover library={lib.type} title={`${lib.type}-a`} className="lib-stack-cover stack-0 stack-n2" />
                          <Cover library={lib.type} title={`${lib.type}-b`} className="lib-stack-cover stack-1 stack-n2" />
                        </>
                      )}
                      <span className="lib-badge">
                        <Icon size={18} />
                      </span>
                    </div>
                    <div className="lib-card-body">
                      <div className="lib-card-title">
                        <h3>{lib.label}</h3>
                        <ArrowRight size={18} className="lib-arrow" />
                      </div>
                      <p className="lib-stats">{libStats(lib)}</p>
                      <div className="lib-meta">
                        {lib.needs_scan ? (
                          <span className="pill pill-warn">目录已变更 · 待扫描</span>
                        ) : lib.last_scan_at > 0 ? (
                          <span className="pill pill-ok">
                            <CheckCircle2 size={12} /> 上次扫描 {formatClock(lib.last_scan_at)}
                          </span>
                        ) : lib.enabled ? (
                          <span className="pill pill-muted">
                            <HardDriveDownload size={12} /> 尚未扫描
                          </span>
                        ) : (
                          <span className="pill pill-muted">未配置目录</span>
                        )}
                      </div>
                    </div>
                  </button>
                );
              })}
            </div>
          </section>

          {!anyItems && !scan?.running && (
            <section className="card onboarding">
              <EmptyState
                icon={<BookOpen size={26} />}
                title="资源库还是空的"
                desc={
                  isAdmin
                    ? '目录已配置好，但还没有扫描。点击下面的按钮开始第一次扫描；之后只有你手动点击才会读取媒体盘。'
                    : '管理员还没有扫描媒体库，稍等片刻再来看看。'
                }
                action={
                  isAdmin ? (
                    <button className="btn btn-primary" disabled={starting !== null} onClick={() => void startScan('all')}>
                      {starting === 'all' ? <Spinner size={16} /> : <ScanLine size={16} />} 扫描全部资源库
                    </button>
                  ) : undefined
                }
              />
            </section>
          )}
        </>
      )}

      <RoamDialog open={roamOpen} onClose={() => setRoamOpen(false)} />
    </div>
  );
}
