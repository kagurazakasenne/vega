import type { LibraryType } from '../types';

export const SPEEDS = [1, 1.25, 1.5, 1.75, 2] as const;

export function formatTime(ms: number): string {
  if (!isFinite(ms) || ms < 0) ms = 0;
  const total = Math.floor(ms / 1000);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
  return `${m}:${String(s).padStart(2, '0')}`;
}

export function formatDuration(ms: number): string {
  if (!ms || ms <= 0) return '0 分钟';
  const totalMin = Math.round(ms / 60000);
  const h = Math.floor(totalMin / 60);
  const m = totalMin % 60;
  if (h >= 1) return m > 0 ? `${h} 小时 ${m} 分钟` : `${h} 小时`;
  if (totalMin <= 0) return '不到 1 分钟';
  return `${totalMin} 分钟`;
}

export function formatClock(sec: number): string {
  if (!sec) return '';
  const d = new Date(sec * 1000);
  const now = new Date();
  const sameDay = d.toDateString() === now.toDateString();
  const pad = (n: number) => String(n).padStart(2, '0');
  if (sameDay) return `今天 ${pad(d.getHours())}:${pad(d.getMinutes())}`;
  if (d.getFullYear() === now.getFullYear()) return `${d.getMonth() + 1} 月 ${d.getDate()} 日 ${pad(d.getHours())}:${pad(d.getMinutes())}`;
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

export function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 MB';
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(2)} GB`;
  if (bytes >= 1024 ** 2) return `${Math.round(bytes / 1024 ** 2)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

export function formatSpeed(rate: number): string {
  return rate === 1 ? '1×' : `${rate}×`;
}

export function percentText(p?: number | null): string {
  if (p === undefined || p === null || !isFinite(p)) return '';
  const v = Math.max(0, Math.min(100, p));
  if (v >= 99.95) return '100%';
  if (v > 0 && v < 0.1) return '<0.1%';
  return `${v.toFixed(v < 10 ? 1 : 0)}%`;
}

export const LIB_META: Record<LibraryType, { label: string; plural: string; unit: string; listUnit: string }> = {
  movies: { label: '电影', plural: '电影', unit: '部', listUnit: '部影片' },
  series: { label: '剧集', plural: '剧集', unit: '集', listUnit: '个播放列表' },
  audiobooks: { label: '有声书', plural: '有声书', unit: '集', listUnit: '本书' },
};

export function libraryLabel(lib: string): string {
  return LIB_META[lib as LibraryType]?.label || lib;
}

export function greeting(): string {
  const h = new Date().getHours();
  if (h < 5) return '夜深了';
  if (h < 11) return '早上好';
  if (h < 13) return '中午好';
  if (h < 18) return '下午好';
  return '晚上好';
}

/** Deterministic 32-bit hash for default cover gradients. */
export function hashCode(str: string): number {
  let h = 2166136261;
  for (let i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return Math.abs(h);
}

export function speedLabel(mode: string): string {
  if (mode === 'remux') return '转封装';
  if (mode === 'transcode') return '转码';
  return '直连';
}
