import { useCallback, useEffect, useRef, useState } from 'react';
import {
  AlertCircle,
  CheckCircle2,
  Film,
  FolderPlus,
  HardDrive,
  Headphones,
  Plus,
  RefreshCw,
  ScanLine,
  Trash2,
  Tv,
  X,
} from 'lucide-react';
import { api, ApiError } from '../../api';
import { useToast } from '../../context/ToastContext';
import type { LibrariesResponse, LibrarySettings, LibraryType, RootSetting, ScanStatus } from '../../types';
import { LIB_META, formatClock, formatDuration } from '../../lib/format';
import { EmptyState, Spinner } from '../../components/Progress';

const LIB_ICON: Record<string, typeof Film> = { movies: Film, series: Tv, audiobooks: Headphones };

function norm(p: string): string {
  let s = p.trim().replace(/\\/g, '/');
  while (s.length > 1 && s.endsWith('/')) s = s.slice(0, -1);
  return s;
}

function conflict(a: string, b: string): boolean {
  return a === b || a.startsWith(b + '/') || b.startsWith(a + '/');
}

// Mirrors the server-side rules so an invalid path is rejected as soon as it is
// typed instead of failing later when the user clicks save.
const RESERVED_ROOTS = ['/proc', '/sys', '/dev', '/etc', '/tmp', '/run', '/usr', '/bin', '/sbin', '/lib', '/lib32', '/lib64', '/var', '/boot', '/root', '/srv', '/opt'];
function reservedPath(p: string): boolean {
  if (p === '/media' || p === '/mnt') return true;
  return RESERVED_ROOTS.some((r) => p === r || p.startsWith(r + '/'));
}

function libStatsText(lib: LibrarySettings): string {
  if (lib.type === 'movies') {
    return lib.item_count > 0 ? `${lib.item_count} 部影片 · ${formatDuration(lib.duration_ms)}` : '暂无影片';
  }
  if (lib.item_count === 0) return '暂无内容';
  return `${lib.playlist_count} ${lib.type === 'audiobooks' ? '本书' : '个播放列表'} · ${lib.item_count} 集 · ${formatDuration(lib.duration_ms)}`;
}

export default function LibrarySettings() {
  const { toast } = useToast();
  const [resp, setResp] = useState<LibrariesResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [drafts, setDrafts] = useState<Record<string, RootSetting[]>>({});
  const [dirty, setDirty] = useState<Record<string, boolean>>({});
  const [pathInput, setPathInput] = useState<Record<string, string>>({});
  const [nameInput, setNameInput] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState<string | null>(null);
  const [scan, setScan] = useState<ScanStatus | null>(null);
  const [scanTarget, setScanTarget] = useState<string>('');
  const pollRef = useRef<number | null>(null);
  const dirtyRef = useRef<Record<string, boolean>>({});
  dirtyRef.current = dirty;

  const applyResp = useCallback((r: LibrariesResponse, force = false) => {
    setResp(r);
    setDrafts((prev) => {
      const next: Record<string, RootSetting[]> = {};
      for (const lib of r.libraries) {
        if (force || !dirtyRef.current[lib.type]) {
          next[lib.type] = lib.roots.map((x) => ({ path: x.path, name: x.name || '' }));
        } else {
          next[lib.type] = prev[lib.type] || [];
        }
      }
      return next;
    });
    setDirty((prev) => {
      const next = { ...prev };
      for (const lib of r.libraries) if (force) next[lib.type] = false;
      return next;
    });
  }, []);

  const load = useCallback(
    async (silent = false) => {
      if (!silent) setLoading(true);
      try {
        const r = await api<LibrariesResponse>('/settings/library');
        applyResp(r, !silent);
        setError('');
      } catch (e) {
        if (!silent) setError(e instanceof ApiError ? e.message : '无法读取资源库设置');
      } finally {
        if (!silent) setLoading(false);
      }
    },
    [applyResp],
  );

  useEffect(() => {
    void load();
  }, [load]);

  // Reflect a scan that is already running (started elsewhere).
  useEffect(() => {
    api<ScanStatus>('/scan/status')
      .then((st) => {
        if (st.running) setScan(st);
      })
      .catch(() => undefined);
  }, []);

  const scanning = !!scan?.running;

  useEffect(() => {
    if (!scanning) return;
    let stopped = false;
    const tick = async () => {
      try {
        const st = await api<ScanStatus>('/scan/status');
        if (stopped) return;
        if (!st.running) {
          const failed = st.phase === 'error';
          setScan(null);
          if (failed) {
            toast(st.current ? `扫描失败：${st.current}` : '扫描失败，请检查目录是否可读', 'error');
          } else {
            toast('扫描完成，资源库已更新', 'success');
          }
          void load(true);
          setScanTarget('');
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

  const setDraft = (lib: LibraryType, roots: RootSetting[]) => {
    setDrafts((d) => ({ ...d, [lib]: roots }));
    setDirty((d) => ({ ...d, [lib]: true }));
  };

  const addRoot = (lib: LibrarySettings) => {
    const raw = pathInput[lib.type] || '';
    const p = norm(raw);
    if (!p) {
      toast('请输入容器内的目录路径，例如 /media/movies', 'error');
      return;
    }
    if (!p.startsWith('/')) {
      toast('目录必须是容器内的绝对路径（以 / 开头）', 'error');
      return;
    }
    if (p === '/') {
      toast('不能把整个根文件系统设为资源库目录', 'error');
      return;
    }
    if (reservedPath(p)) {
      toast(`这个目录是系统保留目录，不能作为资源库目录：${p}`, 'error');
      return;
    }
    const cur = drafts[lib.type] || [];
    if (cur.some((r) => norm(r.path) === p)) {
      toast('这个目录已经在列表里了', 'error');
      return;
    }
    for (const r of cur) {
      if (conflict(p, norm(r.path))) {
        toast(`资源库目录不能相互包含：${r.path}`, 'error');
        return;
      }
    }
    const name = (nameInput[lib.type] || '').trim();
    setDraft(lib.type, [...cur, { path: p, name }]);
    setPathInput((s) => ({ ...s, [lib.type]: '' }));
    setNameInput((s) => ({ ...s, [lib.type]: '' }));
  };

  const removeRoot = (lib: LibrarySettings, index: number) => {
    const cur = drafts[lib.type] || [];
    setDraft(
      lib.type,
      cur.filter((_, i) => i !== index),
    );
  };

  const save = async (lib: LibrarySettings, thenScan = false) => {
    if (busy) return;
    setBusy(lib.type);
    try {
      const roots = (drafts[lib.type] || []).map((r) => ({ path: norm(r.path), name: (r.name || '').trim() }));
      const r = await api<LibrariesResponse>('/settings/library', { method: 'PUT', body: { type: lib.type, roots } });
      setDirty((d) => ({ ...d, [lib.type]: false }));
      dirtyRef.current = { ...dirtyRef.current, [lib.type]: false };
      applyResp(r);
      if (!thenScan) {
        toast(
          roots.length === 0 ? `已保存，「${lib.label}」已停用` : `「${lib.label}」的目录已保存${r.libraries.find((x) => x.type === lib.type)?.needs_scan ? '，点击扫描后生效' : ''}`,
          'success',
        );
        return;
      }
      try {
        const st = await api<ScanStatus>('/scan', { body: { library: lib.type } });
        setScan(st);
        setScanTarget(lib.type);
        toast(`已保存并开始扫描「${lib.label}」`, 'success');
      } catch (e) {
        toast(e instanceof ApiError ? e.message : '已保存，但无法开始扫描', 'error');
      }
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '保存失败', 'error');
    } finally {
      setBusy(null);
    }
  };

  const startScan = async (lib: LibrarySettings) => {
    if (busy || scanning) return;
    setBusy(lib.type);
    try {
      const st = await api<ScanStatus>('/scan', { body: { library: lib.type } });
      setScan(st);
      setScanTarget(lib.type);
      toast(`已开始扫描「${lib.label}」`, 'success');
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '无法开始扫描', 'error');
    } finally {
      setBusy(null);
    }
  };

  if (loading && !resp) {
    return (
      <div className="page-loading">
        <Spinner size={20} /> 正在读取资源库设置…
      </div>
    );
  }

  if (error && !resp) {
    return (
      <EmptyState
        icon={<AlertCircle size={26} />}
        title="无法读取设置"
        desc={error}
        action={
          <button className="btn btn-primary" onClick={() => void load()}>
            <RefreshCw size={16} /> 重试
          </button>
        }
      />
    );
  }

  if (!resp) return null;

  const candidates = resp.candidates;

  return (
    <div className="set-stack">
      <div className="note-box">
        <HardDrive size={18} />
        <div>
          <strong>对机械盘友好</strong>
          <p>
            Vega 不会自动扫描媒体库。只有你点击「保存并扫描」或「立即扫描」时才会读取目录；之后浏览、播放只访问被点到的文件。三个资源库各自独立设置，每个库最多 8 个目录。
          </p>
        </div>
      </div>

      {resp.libraries.map((lib) => {
        const Icon = LIB_ICON[lib.type] || Film;
        const draft = drafts[lib.type] || [];
        const isDirty = !!dirty[lib.type];
        const working = busy === lib.type;
        const isScanningThis = scanning && (scan?.library === lib.type || scan?.library === 'all' || scan?.library === '');
        const serverByPath = new Map(lib.roots.map((r) => [r.path, r]));
        const draftPaths = new Set(draft.map((r) => norm(r.path)));
        const addable = candidates.filter((c) => !draftPaths.has(norm(c.path)));
        return (
          <section key={lib.type} className="card set-card">
            <header className="set-card-head">
              <span className={`set-icon lib-bg-${lib.type}`}>
                <Icon size={20} />
              </span>
              <div className="set-card-title">
                <h3>{lib.label}</h3>
                <p>{lib.description}</p>
              </div>
              <div className="set-card-status">
                {isDirty ? (
                  <span className="pill pill-warn">有未保存的修改</span>
                ) : lib.needs_scan ? (
                  <span className="pill pill-warn">目录已变更 · 待扫描</span>
                ) : lib.last_scan_at > 0 ? (
                  <span className="pill pill-ok">
                    <CheckCircle2 size={12} /> 上次扫描 {formatClock(lib.last_scan_at)}
                  </span>
                ) : lib.roots.length > 0 ? (
                  <span className="pill pill-muted">尚未扫描</span>
                ) : (
                  <span className="pill pill-muted">已停用</span>
                )}
              </div>
            </header>

            <div className="set-stats">
              <span>{libStatsText(lib)}</span>
              {lib.roots.length > 0 && (
                <span className="set-stats-sub">
                  默认目录：<code>{lib.default_dir}</code>
                </span>
              )}
            </div>

            <div className="root-list">
              {draft.length === 0 && (
                <div className="root-empty">
                  <p>
                    <strong>没有配置目录，这个资源库处于停用状态。</strong>
                  </p>
                  <p>从下方选择检测到的目录，或手动输入容器内的绝对路径（例如把 NAS 文件夹挂载到 /media/{lib.type}）。</p>
                </div>
              )}
              {draft.map((r, i) => {
                const srv = serverByPath.get(norm(r.path));
                return (
                  <div key={`${r.path}-${i}`} className="root-row">
                    <div className="root-main">
                      <div className="root-path">
                        <code>{r.path}</code>
                        {srv ? (
                          srv.exists ? (
                            srv.mounted ? (
                              <span className="pill pill-ok">已挂载</span>
                            ) : (
                              <span className="pill pill-ok">目录可用</span>
                            )
                          ) : (
                            <span className="pill pill-danger">目录不存在</span>
                          )
                        ) : (
                          <span className="pill pill-muted">新添加 · 保存后生效</span>
                        )}
                      </div>
                      <div className="root-sub">
                        {srv ? (
                          <span>
                            {srv.item_count} 个文件 · {srv.playlist_count} {lib.type === 'audiobooks' ? '本书' : '个播放列表'}
                          </span>
                        ) : (
                          <span>尚未保存</span>
                        )}
                      </div>
                    </div>
                    <input
                      className="input input-sm root-name"
                      placeholder="显示名称（可选）"
                      value={r.name || ''}
                      maxLength={60}
                      onChange={(e) => {
                        const next = draft.slice();
                        next[i] = { ...r, name: e.target.value };
                        setDraft(lib.type, next);
                      }}
                      aria-label={`${r.path} 的显示名称`}
                    />
                    <button type="button" className="icon-btn danger-hover" onClick={() => removeRoot(lib, i)} aria-label={`移除 ${r.path}`} title="移除目录">
                      <X size={17} />
                    </button>
                  </div>
                );
              })}
            </div>

            <div className="root-add">
              <input
                className="input"
                placeholder={`手动输入容器内路径，例如 ${lib.default_dir}`}
                value={pathInput[lib.type] || ''}
                onChange={(e) => setPathInput((s) => ({ ...s, [lib.type]: e.target.value }))}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    e.preventDefault();
                    addRoot(lib);
                  }
                }}
                spellCheck={false}
                aria-label={`为${lib.label}添加目录路径`}
              />
              <input
                className="input input-name"
                placeholder="显示名称（可选）"
                value={nameInput[lib.type] || ''}
                onChange={(e) => setNameInput((s) => ({ ...s, [lib.type]: e.target.value }))}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    e.preventDefault();
                    addRoot(lib);
                  }
                }}
                maxLength={60}
                aria-label={`${lib.label}新目录的显示名称`}
              />
              <button type="button" className="btn btn-secondary" onClick={() => addRoot(lib)}>
                <Plus size={16} /> 添加
              </button>
            </div>

            {addable.length > 0 && (
              <div className="cand-box">
                <div className="cand-title">
                  <FolderPlus size={15} /> 检测到的目录
                  <small>只做只读探测（不读取文件内容），可一键添加</small>
                </div>
                <div className="cand-list">
                  {addable.map((c) => (
                    <button
                      key={c.path}
                      type="button"
                      className="cand-item"
                      onClick={() => {
                        const cur = drafts[lib.type] || [];
                        if (cur.some((r) => conflict(norm(c.path), norm(r.path)))) {
                          toast('与已有目录重复或相互包含，无法添加', 'error');
                          return;
                        }
                        setDraft(lib.type, [...cur, { path: norm(c.path), name: '' }]);
                      }}
                      title={`添加 ${c.path}`}
                    >
                      <span className="cand-path">
                        <code>{c.path}</code>
                        <small>
                          {c.mounted ? '已挂载' : '未挂载'}
                          {c.in_use ? ' · 使用中' : ''}
                          {!c.exists ? ' · 不存在' : ''}
                        </small>
                      </span>
                      <Plus size={15} />
                    </button>
                  ))}
                </div>
              </div>
            )}

            {isScanningThis && scan && (
              <div className="scan-strip" aria-live="polite">
                <Spinner size={16} />
                <div className="scan-strip-body">
                  <strong>
                    {scan.phase === 'walking'
                      ? `正在整理「${lib.label}」的文件夹…`
                      : scan.phase === 'processing'
                        ? `正在解析 ${scan.done}/${scan.total}`
                        : '正在扫描…'}
                  </strong>
                  {scan.current ? <small>{scan.current}</small> : null}
                  <div className="pbar">
                    <span style={{ width: `${scan.phase === 'processing' && scan.total > 0 ? (scan.done / scan.total) * 100 : 10}%` }} />
                  </div>
                </div>
              </div>
            )}

            <footer className="set-actions">
              {isDirty && (
                <span className="set-actions-hint">保存后需要扫描一次，目录变化才会生效。</span>
              )}
              <div className="set-actions-btns">
                <button type="button" className="btn btn-secondary" disabled={!isDirty || working || isScanningThis} onClick={() => void save(lib, false)}>
                  {working && !isScanningThis ? <Spinner size={15} /> : null} 保存
                </button>
                <button type="button" className="btn btn-secondary" disabled={working || isScanningThis || isDirty} onClick={() => void startScan(lib)} title={isDirty ? '请先保存修改' : '按已保存的目录扫描'}>
                  <ScanLine size={16} /> 立即扫描
                </button>
                <button type="button" className="btn btn-primary" disabled={working || isScanningThis || (!isDirty && !lib.needs_scan && lib.roots.length > 0 && draft.length > 0)} onClick={() => void save(lib, true)}>
                  {working ? <Spinner size={15} /> : <ScanLine size={16} />} 保存并扫描
                </button>
              </div>
            </footer>
          </section>
        );
      })}

      <div className="note-box note-quiet">
        <Trash2 size={16} />
        <div>
          <p>
            移除目录并保存后，该目录下的索引和缩略图会在下一次扫描时清理；已经保存的播放进度按媒体文件保留，重新加入同一目录并扫描后会继续生效。媒体目录以只读方式挂载即可，Vega
            不会向其中写入任何文件。
          </p>
        </div>
      </div>
    </div>
  );
}
