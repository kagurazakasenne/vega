import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { AlertCircle, BookOpen, Compass, Film, Headphones, Play, RefreshCw, Shuffle, Tv } from 'lucide-react';
import { api, ApiError } from '../api';
import type { LibraryType, RoamItem, RoamResponse } from '../types';
import { formatDuration, formatTime, percentText } from '../lib/format';
import Modal from './Modal';
import Cover from './Cover';
import { ProgressBar, Spinner } from './Progress';

type Scope = 'all' | LibraryType;

const SCOPES: { key: Scope; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'movies', label: '电影' },
  { key: 'series', label: '剧集' },
  { key: 'audiobooks', label: '有声书' },
];

const LIB_ICON: Record<string, typeof Film> = { movies: Film, series: Tv, audiobooks: Headphones };

interface RoamDialogProps {
  open: boolean;
  onClose: () => void;
}

/** "Roam" dialog: picks a random movie or playlist from the user's libraries. */
export default function RoamDialog({ open, onClose }: RoamDialogProps) {
  const navigate = useNavigate();
  const [scope, setScope] = useState<Scope>('all');
  const [item, setItem] = useState<RoamItem | null>(null);
  const [total, setTotal] = useState<number | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const reqRef = useRef(0);

  const pick = useCallback(async (nextScope: Scope, exclude: string) => {
    const req = ++reqRef.current;
    setLoading(true);
    setError('');
    try {
      const qs = `library=${nextScope}${exclude ? `&exclude=${encodeURIComponent(exclude)}` : ''}`;
      const res = await api<RoamResponse>(`/roam?${qs}`);
      if (req !== reqRef.current) return;
      setItem(res.item);
      setTotal(res.total);
    } catch (e) {
      if (req !== reqRef.current) return;
      setError(e instanceof ApiError ? e.message : '没能挑出内容，请重试');
    } finally {
      if (req === reqRef.current) setLoading(false);
    }
  }, []);

  // Every time the dialog opens, start fresh from the "all libraries" scope.
  useEffect(() => {
    if (!open) return;
    setScope('all');
    setItem(null);
    setTotal(null);
    void pick('all', '');
    return () => {
      reqRef.current += 1;
    };
  }, [open, pick]);

  const changeScope = (next: Scope) => {
    if (next === scope && !error) return;
    setScope(next);
    setItem(null);
    setTotal(null);
    void pick(next, '');
  };

  const shuffle = () => {
    if (loading) return;
    void pick(scope, item?.key || '');
  };

  const openItem = () => {
    if (!item) return;
    onClose();
    if (item.kind === 'movie') navigate(`/watch/${item.media_id}`);
    else navigate(`/playlist/${item.library}?path=${encodeURIComponent(item.folder_path)}`);
  };

  const Icon = item ? LIB_ICON[item.library] || Film : Compass;
  const pct = item?.percent || 0;
  const finished = pct >= 99.99;
  const started = pct > 0 && !finished;
  const progressLine = () => {
    if (!item) return '';
    if (item.kind === 'movie') {
      if (finished) return item.duration_ms > 0 ? `已看完 · 时长 ${formatTime(item.duration_ms)}` : '已看完';
      if (started) return `已看 ${percentText(pct)} · 看到 ${formatTime(item.progress?.position_ms || 0)} / ${formatTime(item.duration_ms)}`;
      return item.duration_ms > 0 ? `还没看过 · 时长 ${formatTime(item.duration_ms)}` : '还没看过';
    }
    const parts: string[] = [];
    if (finished) parts.push('已全部听完');
    else if (started && item.track_index) parts.push(`听到 第 ${item.track_index} 集`);
    if (started) parts.push(`已听 ${percentText(pct)}`);
    if (parts.length === 0) parts.push('还没开始');
    if (item.track_count) parts.push(`共 ${item.track_count} 集`);
    if (item.duration_ms > 0) parts.push(`时长 ${formatDuration(item.duration_ms)}`);
    return parts.join(' · ');
  };
  const actionLabel = !item
    ? ''
    : item.kind === 'movie'
      ? finished
        ? '重新观看'
        : started
          ? '继续观看'
          : '立即观看'
      : finished
        ? '再听一遍'
        : '查看列表';

  return (
    <Modal open={open} title="漫游" onClose={onClose} width={460}>
      <div className="roam-chips" role="tablist" aria-label="漫游范围">
        {SCOPES.map((s) => (
          <button
            key={s.key}
            type="button"
            role="tab"
            aria-selected={scope === s.key}
            className={`roam-chip ${scope === s.key ? 'is-active' : ''}`}
            onClick={() => changeScope(s.key)}
          >
            {s.label}
          </button>
        ))}
      </div>

      {error && !item ? (
        <div className="roam-empty">
          <AlertCircle size={26} />
          <p>{error}</p>
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => void pick(scope, '')}>
            <RefreshCw size={15} /> 重试
          </button>
        </div>
      ) : !item && !loading && total === 0 ? (
        <div className="roam-empty">
          <BookOpen size={26} />
          <p>这个范围里还没有可以漫游的内容</p>
          <small>换个范围试试，或先在「设置 → 资源库」扫描一次。</small>
        </div>
      ) : (
        <div className={`roam-card ${loading ? 'is-loading' : ''}`} aria-busy={loading}>
          {item ? (
            <>
              <div className="roam-cover-wrap">
                <Cover
                  image={item.cover}
                  library={item.library}
                  title={item.title}
                  variant={item.kind === 'movie' ? 'video' : 'folder'}
                  className={`roam-cover ${item.library === 'audiobooks' ? 'is-audio' : ''}`}
                />
                {loading && (
                  <span className="roam-cover-spin">
                    <Spinner size={22} />
                  </span>
                )}
              </div>
              <div className="roam-info">
                <span className="roam-badge">
                  <Icon size={13} /> {item.library_label}
                </span>
                <h3 className="roam-title">{item.title}</h3>
                <p className="roam-sub">{item.subtitle}</p>
                <div className="roam-progress">
                  {started && <ProgressBar value={pct} />}
                  <span>{progressLine()}</span>
                </div>
              </div>
              <div className="roam-actions">
                <button type="button" className="btn btn-secondary" onClick={shuffle} disabled={loading}>
                  <Shuffle size={16} /> 换一个
                </button>
                <button type="button" className="btn btn-primary" onClick={openItem}>
                  <Play size={16} fill="currentColor" /> {actionLabel}
                </button>
              </div>
              <p className="roam-hint">
                {total !== null && total > 0 ? `${scope === 'all' ? '三个库' : item.library_label}共 ${total} 个可漫游条目 · ` : ''}
                随机挑选，不会改动任何文件
              </p>
            </>
          ) : (
            <div className="roam-empty">
              <Spinner size={22} />
              <p>正在从你的资源库里挑一个…</p>
            </div>
          )}
        </div>
      )}
    </Modal>
  );
}
