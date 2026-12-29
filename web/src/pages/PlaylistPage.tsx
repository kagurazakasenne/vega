import { useCallback, useEffect, useState } from 'react';
import { Navigate, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import {
  AlertCircle,
  ArrowLeft,
  CheckCircle2,
  ChevronRight,
  Clock3,
  FolderOpen,
  ListMusic,
  Pause,
  Play,
  RefreshCw,
} from 'lucide-react';
import { api, ApiError } from '../api';
import { usePlayer } from '../context/PlayerContext';
import type { LibraryType, PlaylistResponse } from '../types';
import { LIB_META, formatClock, formatDuration, formatTime, percentText } from '../lib/format';
import Cover from '../components/Cover';
import { EmptyState, ProgressBar, Spinner } from '../components/Progress';

function isLib(v: string | undefined): v is LibraryType {
  return v === 'movies' || v === 'series' || v === 'audiobooks';
}

export default function PlaylistPage() {
  const params = useParams();
  const [search] = useSearchParams();
  const navigate = useNavigate();
  const player = usePlayer();

  const lib = isLib(params.library) && params.library !== 'movies' ? params.library : null;
  const path = (search.get('path') || '').replace(/^\/+|\/+$/g, '');

  const [data, setData] = useState<PlaylistResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    if (!lib) return;
    setLoading(true);
    try {
      const res = await api<PlaylistResponse>(`/playlist?library=${encodeURIComponent(lib)}&path=${encodeURIComponent(path)}`);
      setData(res);
      setError('');
    } catch (e) {
      setData(null);
      setError(e instanceof ApiError ? e.message : '加载失败，请重试');
    } finally {
      setLoading(false);
    }
  }, [lib, path]);

  useEffect(() => {
    setData(null);
    void load();
  }, [load]);

  // Refresh the list when playback of this playlist advances (so progress bars stay truthful).
  const currentId = player.current?.id;
  useEffect(() => {
    if (!data || !currentId) return;
    const inList = data.tracks.some((t) => t.id === currentId);
    if (!inList) return;
    const t = window.setTimeout(() => void load(), 600);
    return () => window.clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentId]);

  if (!lib) return <Navigate to="/" replace />;
  const meta = LIB_META[lib];
  const isAudio = lib === 'audiobooks';

  if (loading && !data) {
    return (
      <div className="page">
        <div className="page-loading">
          <Spinner size={22} /> 正在读取播放列表…
        </div>
      </div>
    );
  }

  if (error || !data) {
    return (
      <div className="page">
        <EmptyState
          icon={<AlertCircle size={26} />}
          title="无法打开这个播放列表"
          desc={error || '播放列表不存在'}
          action={
            <div className="row gap-8">
              <button className="btn btn-secondary" onClick={() => navigate(`/browse/${lib}`)}>
                <ArrowLeft size={16} /> 返回{meta.label}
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

  const { folder, tracks, progress } = data;
  const parentPath = path.includes('/') ? path.slice(0, path.lastIndexOf('/')) : '';
  const finished = !!progress && (progress.completed && progress.track_index >= progress.track_count);
  const resumeIndex = progress ? Math.max(0, Math.min(tracks.length - 1, progress.track_index - 1)) : 0;
  // Same 3 s threshold the player uses before resuming, so the header button,
  // the "听到这里 / 看到这里" pill and the actual resume behaviour always agree.
  const hasProgress = !!progress && (progress.position_ms > 3000 || progress.track_index > 1 || progress.completed);

  const sameQueue =
    isAudio && player.active && player.playlist?.library === lib && player.playlist?.path === path && !!player.current;

  const playVideoAt = (i: number, fromStart = false) => {
    const t = tracks[i];
    if (!t) return;
    const q = new URLSearchParams({ lib, folder: path });
    if (fromStart) q.set('start', '1');
    navigate(`/watch/${t.id}?${q.toString()}`);
  };

  const playAudioAt = (i: number, fromStart = false) => {
    const t = tracks[i];
    if (!t) return;
    if (sameQueue && player.current?.id === t.id && !fromStart) {
      player.toggle();
      return;
    }
    player.playQueue({ library: lib, path, name: folder.name, cover: folder.cover }, tracks, i, fromStart);
  };

  const playAt = (i: number, fromStart = false) => {
    if (isAudio) playAudioAt(i, fromStart);
    else playVideoAt(i, fromStart);
  };

  const primary = () => {
    if (sameQueue) {
      if (player.current?.id === tracks[resumeIndex]?.id || !finished) {
        // If the user is on a different track than the resume pointer, jump to the resume pointer.
        if (player.current?.id !== tracks[resumeIndex]?.id && hasProgress && !finished) {
          playAudioAt(resumeIndex);
          return;
        }
        player.toggle();
        return;
      }
    }
    playAt(finished ? 0 : resumeIndex, finished);
  };

  const primaryLabel = () => {
    if (sameQueue) return player.playing ? '暂停播放' : '继续播放';
    if (finished) return '重新播放';
    if (hasProgress) return `继续播放 · 第 ${resumeIndex + 1} ${meta.unit}`;
    return '开始播放';
  };

  const parentLabel = parentPath ? parentPath.split('/').pop() : meta.label;

  return (
    <div className="page">
      <nav className="crumbs" aria-label="路径">
        <button type="button" className="crumbs-back" onClick={() => navigate(parentPath ? `/browse/${lib}?path=${encodeURIComponent(parentPath)}` : `/browse/${lib}`)} aria-label="返回上一级">
          <ArrowLeft size={18} />
        </button>
        <div className="crumbs-list">
          <span className="crumb">
            <button type="button" className="crumb-link" onClick={() => navigate(`/browse/${lib}`)}>
              {meta.label}
            </button>
            <ChevronRight size={14} className="crumb-sep" />
          </span>
          {path !== '' && (
            <span className="crumb">
              <button type="button" className="crumb-link" onClick={() => navigate(parentPath ? `/browse/${lib}?path=${encodeURIComponent(parentPath)}` : `/browse/${lib}`)}>
                {parentLabel}
              </button>
              <ChevronRight size={14} className="crumb-sep" />
            </span>
          )}
          <span className="crumb">
            <span className="crumb-current">{folder.name}</span>
          </span>
        </div>
      </nav>

      <header className="pl-head">
        <div className="pl-art">
          <Cover image={folder.cover} library={lib} title={folder.name} variant="folder" className="pl-cover" />
        </div>
        <div className="pl-info">
          <span className="chip">{isAudio ? '有声书' : '剧集'}</span>
          <h1>{folder.name}</h1>
          <p className="pl-meta">
            <ListMusic size={15} /> {tracks.length} {meta.unit}
            {data.duration_ms > 0 ? ` · ${formatDuration(data.duration_ms)}` : ''}
            {folder.total_count > tracks.length ? ` · 含子文件夹共 ${folder.total_count} ${meta.unit}` : ''}
          </p>

          {progress ? (
            <div className="pl-progress">
              <div className="pl-progress-row">
                <span>
                  {finished ? (
                    <>
                      <CheckCircle2 size={15} /> 已全部{isAudio ? '听完' : '看完'}
                    </>
                  ) : (
                    <>
                      上次{isAudio ? '听到' : '看到'} 第 {progress.track_index} {meta.unit} · {percentText(progress.percent)}
                    </>
                  )}
                </span>
                <small>
                  <Clock3 size={12} /> {formatClock(progress.updated_at)}
                </small>
              </div>
              <ProgressBar value={progress.percent} />
            </div>
          ) : (
            <p className="pl-note">还没有播放记录，点击开始后会逐集自动保存进度。</p>
          )}

          <div className="pl-actions">
            <button type="button" className="btn btn-primary btn-lg" onClick={primary} disabled={tracks.length === 0}>
              {sameQueue && player.playing ? <Pause size={19} fill="currentColor" /> : <Play size={19} fill="currentColor" />}
              {primaryLabel()}
            </button>
            {hasProgress && (
              <button type="button" className="btn btn-secondary btn-lg" onClick={() => playAt(0, true)} disabled={tracks.length === 0}>
                <RefreshCw size={17} /> 从头播放
              </button>
            )}
            {folder.total_count > tracks.length && (
              <button type="button" className="btn btn-ghost btn-lg" onClick={() => navigate(`/browse/${lib}?path=${encodeURIComponent(path)}`)}>
                <FolderOpen size={17} /> 子文件夹
              </button>
            )}
          </div>
        </div>
      </header>

      {tracks.length === 0 ? (
        <EmptyState
          icon={<ListMusic size={26} />}
          title="播放列表里还没有内容"
          desc="这个文件夹里没有可直接播放的文件。"
          action={
            <button className="btn btn-secondary" onClick={() => navigate(`/browse/${lib}?path=${encodeURIComponent(path)}`)}>
              <ArrowLeft size={16} /> 去浏览文件夹
            </button>
          }
        />
      ) : (
        <section className="section">
          <div className="section-head">
            <h2>全部{isAudio ? '音频' : '剧集'}</h2>
            <span className="section-note">{isAudio ? '点击任意一集开始或继续播放' : '点击任意一集开始或继续观看'}</span>
          </div>
          <ol className="track-list">
            {tracks.map((t, i) => {
              const isCurrent = sameQueue && player.current?.id === t.id;
              const tp = t.progress;
              const tPct = tp && tp.duration_ms > 0 ? Math.min(100, (tp.position_ms / tp.duration_ms) * 100) : 0;
              const tDone = !!tp?.completed;
              const tStarted = !!tp && !tDone && tp.position_ms > 3000;
              const isResume = hasProgress && !!progress && progress.media_id === t.id && !finished;
              return (
                <li key={t.id}>
                  <button
                    type="button"
                    className={`track-row ${isCurrent ? 'is-current' : ''} ${isResume && !isCurrent ? 'is-resume' : ''}`}
                    onClick={() => playAt(i)}
                  >
                    <span className="track-index">
                      {isCurrent ? (
                        player.playing ? (
                          <span className="eq" aria-label="正在播放">
                            <i />
                            <i />
                            <i />
                          </span>
                        ) : (
                          <Pause size={15} fill="currentColor" />
                        )
                      ) : tDone ? (
                        <CheckCircle2 size={17} className="track-done" />
                      ) : (
                        <span>{i + 1}</span>
                      )}
                    </span>
                    <span className="track-main">
                      <span className="track-title">{t.title}</span>
                      <span className="track-file">{t.file_name}</span>
                      {tStarted && (
                        <span className="track-progress">
                          <ProgressBar value={tPct} />
                          <small>已{isAudio ? '听' : '看'} {percentText(tPct)}</small>
                        </span>
                      )}
                    </span>
                    <span className="track-side">
                      {isResume && <span className="pill pill-accent">{isAudio ? '听到这里' : '看到这里'}</span>}
                      {isCurrent && <span className="pill pill-accent">正在播放</span>}
                      <span className="track-dur">{formatTime(t.duration_ms)}</span>
                      <span className="track-play" aria-hidden="true">
                        <Play size={15} fill="currentColor" />
                      </span>
                    </span>
                  </button>
                </li>
              );
            })}
          </ol>
        </section>
      )}
    </div>
  );
}
