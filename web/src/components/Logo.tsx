import { useId } from 'react';

export function LogoMark({ size = 32, className }: { size?: number; className?: string }) {
  const id = useId().replace(/:/g, '');
  return (
    <svg width={size} height={size} viewBox="0 0 64 64" className={className} aria-hidden="true">
      <defs>
        <linearGradient id={`bg${id}`} x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" stopColor="#7C86F2" />
          <stop offset="0.52" stopColor="#4F5BD5" />
          <stop offset="1" stopColor="#323DA8" />
        </linearGradient>
        <linearGradient id={`st${id}`} x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" stopColor="#FFE2A6" />
          <stop offset="1" stopColor="#E8A33D" />
        </linearGradient>
      </defs>
      <rect width="64" height="64" rx="15" fill={`url(#bg${id})`} />
      <path
        d="M13 45.5c7.2 3.6 13.4 3.6 19 0 5.6 3.6 11.8 3.6 19 0"
        fill="none"
        stroke="#fff"
        strokeOpacity=".5"
        strokeWidth="3.4"
        strokeLinecap="round"
      />
      <path
        d="M25 18.2c0-2.3 2.5-3.7 4.5-2.5l17.4 10.3c1.9 1.1 1.9 3.9 0 5L29.5 41.3c-2 1.2-4.5-.2-4.5-2.5V18.2z"
        fill="#fff"
      />
      <path d="M15.5 9.6l1.7 4 4 1.7-4 1.7-1.7 4-1.7-4-4-1.7 4-1.7z" fill={`url(#st${id})`} />
    </svg>
  );
}

export function Wordmark({ compact = false }: { compact?: boolean }) {
  return (
    <span className="wordmark">
      <LogoMark size={compact ? 28 : 32} />
      {!compact && (
        <span className="wordmark-text">
          <strong>Vega</strong>
          <small>影视 · 有声书</small>
        </span>
      )}
    </span>
  );
}
