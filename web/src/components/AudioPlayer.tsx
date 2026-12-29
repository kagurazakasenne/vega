import { useEffect, useState } from 'react';
import {
  AlertCircle,
  ChevronDown,
  ChevronUp,
  ListMusic,
  Pause,
  Play,
  RotateCcw,
  SkipBack,
  SkipForward,
  Square,
  X,
} from 'lucide-react';
import { usePlayer } from '../context/PlayerContext';
import { formatSpeed, formatTime } from '../lib/format';
import Cover from './Cover';
import SeekBar from './SeekBar';
import SpeedPicker from './SpeedPicker';
import { Spinner } from './Progress';

function PlayButton({ size = 'md' }: { size?: 'sm' | 'md' | 'lg' }) {
  const p = usePlayer();
  const waiting = p.buffering || !!p.preparing;
  return (
    <button
      type="button"
      className={`play-btn play-btn-${size}`}
      onClick={p.toggle}
      disabled={!!p.error && !p.current}
      aria-label={p.playing ? '暂停' : '播放'}
    >
      {waiting && !p.playing ? <Spinner size={size === 'sm' ? 18 : size === 'lg' ? 32 : 24} /> : p.playing ? <Pause size={size === 'sm' ? 20 : size === 'lg' ? 32 : 26} fill="currentColor" /> : <Play size={size === 'sm' ? 20 : size === 'lg' ? 32 : 26} fill="currentColor" />}
    </button>
  );
}

export default function AudioPlayer() {
  const p = usePlayer();
  const [scrub, setScrub] = useState<number | null>(null);

  // Close the Now Playing sheet with Escape.
  useEffect(() => {
    if (!p.expanded) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') p.setExpanded(false);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [p.expanded, p]);

  if (!p.active || !p.current) return null;
  const track = p.current;
  const total = p.durationMs || track.duration_ms || 0;
  const shown = scrub ?? p.currentTimeMs;
  const prepPct = p.preparing ? Math.max(0, Math.min(100, p.preparing.progress || 0)) : 0;
  const playlistName = p.playlist?.name || '';

  return (
    <>
      <div className="player-bar" role="region" aria-label="音频播放器">
        <div className="pb-progress" aria-hidden="true">
          <span style={{ width: `${total > 0 ? Math.min(100, (shown / total) * 100) : 0}%` }} />
        </div>
        <div className="pb-inner">
          <button type="button" className="pb-meta" onClick={() => p.setExpanded(true)} aria-label="展开正在播放">
            <Cover image={track.thumb} library={track.library} title={track.title} variant="audio" className="pb-cover" />
            <span className="pb-text">
              <strong>{track.title}</strong>
              <small>
                {playlistName ? `${playlistName} · ` : ''}
                {p.index + 1}/{p.queue.length}
              </small>
            </span>
          </button>

          <div className="pb-center">
            <div className="pb-controls">
              <button type="button" className="icon-btn" onClick={p.prev} disabled={!p.hasPrev && p.currentTimeMs < 3000} aria-label="上一集">
                <SkipBack size={20} fill="currentColor" />
              </button>
              <PlayButton />
              <button type="button" className="icon-btn" onClick={p.next} disabled={!p.hasNext} aria-label="下一集">
                <SkipForward size={20} fill="currentColor" />
              </button>
            </div>
            <div className="pb-seek">
              <span className="pb-time">{formatTime(shown)}</span>
              <SeekBar
                value={shown}
                max={total}
                onSeek={(v) => p.seek(v)}
                onScrub={(v) => setScrub(v)}
                disabled={total <= 0 || !!p.error}
              />
              <span className="pb-time pb-time-total">{formatTime(total)}</span>
            </div>
          </div>

          <div className="pb-right">
            <button type="button" className="chip-btn" onClick={() => p.setExpanded(true)} aria-label="倍速与播放设置">
              {formatSpeed(p.speed)}
            </button>
            <button type="button" className="icon-btn pb-expand" onClick={() => p.setExpanded(true)} aria-label="展开播放器">
              <ChevronUp size={20} />
            </button>
            <button type="button" className="icon-btn pb-stop" onClick={p.stop} aria-label="结束播放">
              <X size={19} />
            </button>
          </div>
        </div>
        {p.preparing && (
          <div className="pb-status">
            <Spinner size={13} /> 正在准备音频流 {prepPct > 0 ? `${Math.round(prepPct)}%` : '…'}
          </div>
        )}
        {p.error && (
          <div className="pb-status pb-status-error">
            <AlertCircle size={14} />
            <span>{p.error}</span>
            <button type="button" className="link-btn" onClick={p.retry}>
              <RotateCcw size={13} /> 重试
            </button>
          </div>
        )}
      </div>

      {p.expanded && (
        <div className="np" role="dialog" aria-modal="true" aria-label="正在播放">
          <div className="np-inner">
            <div className="np-top">
              <button type="button" className="icon-btn" onClick={() => p.setExpanded(false)} aria-label="收起">
                <ChevronDown size={22} />
              </button>
              <div className="np-top-title">
                <small>正在播放</small>
                <strong>{playlistName || 'Vega'}</strong>
              </div>
              <button type="button" className="icon-btn" onClick={p.stop} aria-label="结束播放">
                <Square size={16} />
              </button>
            </div>

            <div className="np-art">
              <Cover image={track.thumb} library={track.library} title={track.title} variant="audio" className="np-cover" />
            </div>

            <div className="np-meta">
              <h2>{track.title}</h2>
              <p>
                <ListMusic size={14} /> 第 {p.index + 1} / {p.queue.length} 集
                {total > 0 ? ` · ${formatTime(total)}` : ''}
              </p>
            </div>

            <div className="np-seek">
              <SeekBar
                value={shown}
                max={total}
                onSeek={(v) => p.seek(v)}
                onScrub={(v) => setScrub(v)}
                disabled={total <= 0 || !!p.error}
              />
              <div className="np-times">
                <span>{formatTime(shown)}</span>
                <span>{total > 0 ? `-${formatTime(Math.max(0, total - shown))}` : ''}</span>
              </div>
            </div>

            {p.error ? (
              <div className="np-error">
                <AlertCircle size={16} /> <span>{p.error}</span>
                <button type="button" className="link-btn" onClick={p.retry}>
                  <RotateCcw size={13} /> 重试
                </button>
              </div>
            ) : p.preparing ? (
              <div className="np-prep">
                <Spinner size={15} /> 正在准备音频流 {prepPct > 0 ? `${Math.round(prepPct)}%` : '…'}
                {p.preparing.message ? <small>{p.preparing.message}</small> : null}
              </div>
            ) : null}

            <div className="np-controls">
              <button type="button" className="icon-btn np-skip" onClick={p.prev} aria-label="上一集">
                <SkipBack size={28} fill="currentColor" />
              </button>
              <PlayButton size="lg" />
              <button type="button" className="icon-btn np-skip" onClick={p.next} disabled={!p.hasNext} aria-label="下一集">
                <SkipForward size={28} fill="currentColor" />
              </button>
            </div>

            <div className="np-speed">
              <span className="np-label">倍速</span>
              <SpeedPicker value={p.speed} onChange={p.setSpeed} />
            </div>
          </div>
        </div>
      )}
    </>
  );
}
