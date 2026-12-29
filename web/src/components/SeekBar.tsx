import { useRef, useState, type CSSProperties } from 'react';

interface SeekBarProps {
  value: number;
  max: number;
  buffered?: number;
  onSeek: (ms: number) => void;
  onScrub?: (ms: number | null) => void;
  disabled?: boolean;
  ariaLabel?: string;
  className?: string;
}

/** Accessible scrubber: a native range input drives a custom-drawn track. */
export default function SeekBar({ value, max, buffered, onSeek, onScrub, disabled, ariaLabel, className = '' }: SeekBarProps) {
  const [dragVal, setDragVal] = useState<number | null>(null);
  const dragRef = useRef<number | null>(null);
  const safeMax = Math.max(1, max || 0);
  const shown = Math.max(0, Math.min(safeMax, dragVal ?? value ?? 0));
  const pct = (shown / safeMax) * 100;
  const bufPct = buffered !== undefined && max > 0 ? Math.max(0, Math.min(100, (buffered / max) * 100)) : 0;

  const commit = () => {
    const v = dragRef.current;
    dragRef.current = null;
    setDragVal(null);
    onScrub?.(null);
    if (v !== null) onSeek(v);
  };

  const style = { '--seek-pct': `${pct}%` } as CSSProperties;

  return (
    <div className={`seek ${disabled ? 'is-disabled' : ''} ${className}`} style={style}>
      <div className="seek-track">
        {bufPct > 0 && <span className="seek-buffer" style={{ width: `${bufPct}%` }} />}
        <span className="seek-fill" />
        <span className="seek-thumb" />
      </div>
      <input
        type="range"
        min={0}
        max={safeMax}
        step={100}
        value={shown}
        disabled={disabled}
        aria-label={ariaLabel || '播放进度'}
        onChange={(e) => {
          const v = Number(e.target.value);
          dragRef.current = v;
          setDragVal(v);
          onScrub?.(v);
        }}
        onPointerUp={commit}
        onTouchEnd={commit}
        onKeyUp={commit}
        onBlur={() => {
          if (dragRef.current !== null) commit();
        }}
      />
    </div>
  );
}
