import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import {
  AlertCircle,
  Check,
  Copy,
  Film,
  Headphones,
  KeyRound,
  LogOut,
  Monitor,
  Moon,
  Palette,
  ShieldCheck,
  Sun,
  Trash2,
  Tv,
  UserPlus,
  Users,
  UserRound,
  Zap,
} from 'lucide-react';
import { api, ApiError } from '../api';
import { useAuth } from '../context/AuthContext';
import { useTheme, type ThemeMode } from '../context/ThemeContext';
import { useToast } from '../context/ToastContext';
import type { HealthResponse, User, UserStats } from '../types';
import { formatClock } from '../lib/format';
import Modal from '../components/Modal';
import { Spinner } from '../components/Progress';
import LibrarySettings from './settings/LibrarySettings';
import PlaybackSettings from './settings/PlaybackSettings';

type TabKey = 'library' | 'playback' | 'account' | 'users';

const TABS: { key: TabKey; label: string; icon: typeof Film; adminOnly?: boolean }[] = [
  { key: 'library', label: '资源库', icon: Film, adminOnly: true },
  { key: 'playback', label: '播放与缓存', icon: Zap, adminOnly: true },
  { key: 'account', label: '账号与安全', icon: UserRound },
  { key: 'users', label: '成员', icon: Users, adminOnly: true },
];

function isTab(v: string | null): v is TabKey {
  return v === 'library' || v === 'playback' || v === 'account' || v === 'users';
}

export default function SettingsPage() {
  const { user } = useAuth();
  const isAdmin = user?.role === 'admin';
  const [search, setSearch] = useSearchParams();
  const rawTab = search.get('tab');
  const visibleTabs = TABS.filter((t) => !t.adminOnly || isAdmin);
  const fallback: TabKey = isAdmin ? 'library' : 'account';
  const tab: TabKey = isTab(rawTab) && visibleTabs.some((t) => t.key === rawTab) ? rawTab : fallback;

  const setTab = (t: TabKey) => {
    const next = new URLSearchParams(search);
    next.set('tab', t);
    setSearch(next, { replace: true });
  };

  return (
    <div className="page">
      <header className="page-head">
        <div>
          <h1>{isAdmin ? '设置' : '我的'}</h1>
          <p className="page-sub">
            {isAdmin ? '资源库目录、播放与缓存、账号安全与家庭成员都在这里管理。' : '管理你的账号、外观与登录安全。'}
          </p>
        </div>
      </header>

      <div className="seg-tabs" role="tablist" aria-label="设置分类">
        {visibleTabs.map((t) => (
          <button
            key={t.key}
            type="button"
            role="tab"
            aria-selected={tab === t.key}
            className={`seg-tab ${tab === t.key ? 'is-active' : ''}`}
            onClick={() => setTab(t.key)}
          >
            <t.icon size={16} />
            <span>{t.label}</span>
          </button>
        ))}
      </div>

      {tab === 'library' && isAdmin && <LibrarySettings />}
      {tab === 'playback' && isAdmin && <PlaybackSettings />}
      {tab === 'account' && <AccountTab />}
      {tab === 'users' && isAdmin && <UsersTab />}
    </div>
  );
}

/* ------------------------------------------------------------------ */
/* Account & security                                                  */
/* ------------------------------------------------------------------ */

function AccountTab() {
  const { user, logout, refresh } = useAuth();
  const { mode, setMode } = useTheme();
  const { toast } = useToast();
  const [stats, setStats] = useState<UserStats | null>(null);
  const [health, setHealth] = useState<HealthResponse | null>(null);
  const [copied, setCopied] = useState(false);
  const [curPwd, setCurPwd] = useState('');
  const [newPwd, setNewPwd] = useState('');
  const [confirmPwd, setConfirmPwd] = useState('');
  const [pwdBusy, setPwdBusy] = useState(false);
  const [pwdError, setPwdError] = useState('');

  useEffect(() => {
    api<{ user: User; stats: UserStats }>('/auth/me')
      .then((r) => setStats(r.stats))
      .catch(() => undefined);
    api<HealthResponse>('/health')
      .then((h) => setHealth(h))
      .catch(() => undefined);
    void refresh();
  }, [refresh]);

  const copyFp = async () => {
    if (!health?.tls_fingerprint) return;
    try {
      await navigator.clipboard.writeText(health.tls_fingerprint);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      toast('复制失败，请手动选择文本复制', 'error');
    }
  };

  const changePwd = async (e: FormEvent) => {
    e.preventDefault();
    setPwdError('');
    if (!curPwd || !newPwd) {
      setPwdError('请填写当前密码和新密码');
      return;
    }
    if (newPwd.length < 10) {
      setPwdError('新密码至少需要 10 个字符');
      return;
    }
    if (newPwd !== confirmPwd) {
      setPwdError('两次输入的新密码不一致');
      return;
    }
    setPwdBusy(true);
    try {
      await api<void>('/auth/change-password', { body: { current_password: curPwd, new_password: newPwd } });
      setCurPwd('');
      setNewPwd('');
      setConfirmPwd('');
      toast('密码已修改，其他设备上的登录已失效', 'success');
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) setPwdError('当前密码不正确');
      else setPwdError(err instanceof ApiError ? err.message : '修改密码失败');
    } finally {
      setPwdBusy(false);
    }
  };

  if (!user) return null;
  const initial = (user.display_name || user.username).trim().slice(0, 1).toUpperCase();
  const themes: { key: ThemeMode; label: string; icon: typeof Sun }[] = [
    { key: 'light', label: '浅色', icon: Sun },
    { key: 'dark', label: '深色', icon: Moon },
    { key: 'system', label: '跟随系统', icon: Monitor },
  ];

  return (
    <div className="set-stack">
      <section className="card set-card">
        <div className="profile-row">
          <span className="avatar avatar-lg" aria-hidden="true">
            {initial}
          </span>
          <div className="profile-main">
            <h3>{user.display_name || user.username}</h3>
            <p>
              @{user.username} · <span className={`pill ${user.role === 'admin' ? 'pill-accent' : 'pill-muted'}`}>{user.role === 'admin' ? '管理员' : '成员'}</span>
            </p>
            <small>加入于 {formatClock(user.created_at)}</small>
          </div>
          <div className="profile-stats">
            <div>
              <strong>{stats?.completed ?? '–'}</strong>
              <small>已看完 / 听完</small>
            </div>
            <div>
              <strong>{stats?.in_progress ?? '–'}</strong>
              <small>进行中</small>
            </div>
          </div>
        </div>
      </section>

      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <Palette size={20} />
          </span>
          <div className="set-card-title">
            <h3>外观</h3>
            <p>浅色与深色都按 Apple 的层级与对比度调校；也可以跟随系统的日夜切换。</p>
          </div>
        </header>
        <div className="theme-opts" role="radiogroup" aria-label="外观">
          {themes.map((t) => (
            <button
              key={t.key}
              type="button"
              role="radio"
              aria-checked={mode === t.key}
              className={`theme-opt ${mode === t.key ? 'is-active' : ''}`}
              onClick={() => setMode(t.key)}
            >
              <span className={`theme-swatch swatch-${t.key}`}>
                <t.icon size={18} />
              </span>
              <span>{t.label}</span>
              {mode === t.key && <Check size={16} className="theme-check" />}
            </button>
          ))}
        </div>
      </section>

      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <KeyRound size={20} />
          </span>
          <div className="set-card-title">
            <h3>修改密码</h3>
            <p>修改后，其他设备上的登录会立即失效。密码至少 10 个字符。</p>
          </div>
        </header>
        <form className="pwd-form" onSubmit={changePwd} noValidate>
          {pwdError && (
            <div className="alert alert-error" role="alert">
              <AlertCircle size={16} />
              <span>{pwdError}</span>
            </div>
          )}
          <label className="field">
            <span>当前密码</span>
            <input type="password" value={curPwd} onChange={(e) => setCurPwd(e.target.value)} autoComplete="current-password" />
          </label>
          <div className="field-row">
            <label className="field">
              <span>新密码</span>
              <input type="password" value={newPwd} onChange={(e) => setNewPwd(e.target.value)} autoComplete="new-password" placeholder="至少 10 个字符" />
            </label>
            <label className="field">
              <span>确认新密码</span>
              <input type="password" value={confirmPwd} onChange={(e) => setConfirmPwd(e.target.value)} autoComplete="new-password" />
            </label>
          </div>
          <div className="form-actions">
            <button type="submit" className="btn btn-primary" disabled={pwdBusy}>
              {pwdBusy ? <Spinner size={16} /> : <KeyRound size={16} />} 更新密码
            </button>
          </div>
        </form>
      </section>

      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <ShieldCheck size={20} />
          </span>
          <div className="set-card-title">
            <h3>安全与连接</h3>
            <p>Vega 默认同时提供 HTTP 与 HTTPS。HTTPS 使用自签名证书（TLS 1.2+，仅 AEAD 套件），指纹在重启后保持不变。</p>
          </div>
        </header>
        <div className="sec-grid">
          <div className="sec-item">
            <span>密码存储</span>
            <strong>Argon2id（64 MiB · 3 轮 · 4 线程）</strong>
          </div>
          <div className="sec-item">
            <span>会话保护</span>
            <strong>256 位随机令牌 · HttpOnly + SameSite=Strict</strong>
          </div>
          <div className="sec-item">
            <span>传输加密</span>
            <strong>TLS 1.2 / 1.3 · ECDSA P-256 自签证书</strong>
          </div>
          <div className="sec-item">
            <span>HTTPS 端口</span>
            <strong>{health?.tls_port ? `${window.location.hostname}:${health.tls_port}` : '8443'}</strong>
          </div>
        </div>
        {health?.tls_fingerprint && (
          <div className="fp-box">
            <span>证书指纹（SHA-256）</span>
            <div className="fp-row">
              <code>{health.tls_fingerprint}</code>
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => void copyFp()}>
                {copied ? <Check size={14} /> : <Copy size={14} />} {copied ? '已复制' : '复制'}
              </button>
            </div>
          </div>
        )}
      </section>

      <div className="set-savebar">
        <span className="set-savebar-text">
          <UserRound size={15} /> 当前登录：{user.display_name || user.username}
        </span>
        <button type="button" className="btn btn-danger-soft" onClick={() => void logout()}>
          <LogOut size={16} /> 退出登录
        </button>
      </div>
    </div>
  );
}

/* ------------------------------------------------------------------ */
/* Members                                                             */
/* ------------------------------------------------------------------ */

function UsersTab() {
  const { user } = useAuth();
  const { toast } = useToast();
  const [users, setUsers] = useState<User[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [role, setRole] = useState<'member' | 'admin'>('member');
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState('');
  const [toDelete, setToDelete] = useState<User | null>(null);
  const [deleting, setDeleting] = useState(false);

  const load = useCallback(async () => {
    try {
      const r = await api<{ users: User[] }>('/users');
      setUsers(r.users);
      setError('');
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '无法读取成员列表');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const create = async (e: FormEvent) => {
    e.preventDefault();
    setFormError('');
    const u = username.trim();
    if (!u) {
      setFormError('请输入用户名');
      return;
    }
    if (password.length < 10) {
      setFormError('密码至少需要 10 个字符');
      return;
    }
    setBusy(true);
    try {
      await api<{ user: User }>('/users', {
        body: { username: u, password, display_name: displayName.trim() || u, role },
      });
      setUsername('');
      setDisplayName('');
      setPassword('');
      setRole('member');
      toast('成员已创建，可以在其他设备上登录了', 'success');
      await load();
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : '创建成员失败');
    } finally {
      setBusy(false);
    }
  };

  const doDelete = async () => {
    if (!toDelete || deleting) return;
    setDeleting(true);
    try {
      await api<void>(`/users/${toDelete.id}`, { method: 'DELETE' });
      toast(`已删除成员「${toDelete.display_name || toDelete.username}」`, 'success');
      setToDelete(null);
      await load();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '删除成员失败', 'error');
    } finally {
      setDeleting(false);
    }
  };

  return (
    <div className="set-stack">
      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <UserPlus size={20} />
          </span>
          <div className="set-card-title">
            <h3>添加成员</h3>
            <p>每个成员都有独立的播放进度。管理员可以扫描与修改设置，成员只能浏览与播放。</p>
          </div>
        </header>
        <form className="user-form" onSubmit={create} noValidate>
          {formError && (
            <div className="alert alert-error" role="alert">
              <AlertCircle size={16} />
              <span>{formError}</span>
            </div>
          )}
          <div className="field-row">
            <label className="field">
              <span>用户名</span>
              <input value={username} onChange={(e) => setUsername(e.target.value)} placeholder="3–32 位字母、数字、._-" autoCapitalize="none" spellCheck={false} />
            </label>
            <label className="field">
              <span>显示名称</span>
              <input value={displayName} onChange={(e) => setDisplayName(e.target.value)} placeholder="例如 妈妈" maxLength={40} />
            </label>
          </div>
          <div className="field-row">
            <label className="field">
              <span>初始密码</span>
              <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="至少 10 个字符" autoComplete="new-password" />
            </label>
            <label className="field">
              <span>角色</span>
              <select value={role} onChange={(e) => setRole(e.target.value as 'member' | 'admin')}>
                <option value="member">成员</option>
                <option value="admin">管理员</option>
              </select>
            </label>
          </div>
          <div className="form-actions">
            <button type="submit" className="btn btn-primary" disabled={busy}>
              {busy ? <Spinner size={16} /> : <UserPlus size={16} />} 创建成员
            </button>
          </div>
        </form>
      </section>

      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <Users size={20} />
          </span>
          <div className="set-card-title">
            <h3>全部成员</h3>
            <p>共 {users.length} 个账号。</p>
          </div>
        </header>
        {loading ? (
          <div className="page-loading">
            <Spinner size={18} /> 正在加载…
          </div>
        ) : error ? (
          <div className="alert alert-error">
            <AlertCircle size={16} />
            <span>{error}</span>
          </div>
        ) : (
          <div className="user-list">
            {users.map((u) => {
              const self = u.id === user?.id;
              return (
                <div key={u.id} className="user-row">
                  <span className="avatar" aria-hidden="true">
                    {(u.display_name || u.username).trim().slice(0, 1).toUpperCase()}
                  </span>
                  <div className="user-row-main">
                    <strong>
                      {u.display_name || u.username}
                      {self && <span className="pill pill-muted user-self">当前账号</span>}
                    </strong>
                    <small>
                      @{u.username} · 加入于 {formatClock(u.created_at)}
                    </small>
                  </div>
                  <span className={`pill ${u.role === 'admin' ? 'pill-accent' : 'pill-muted'}`}>{u.role === 'admin' ? '管理员' : '成员'}</span>
                  <button
                    type="button"
                    className="icon-btn danger-hover"
                    disabled={self}
                    onClick={() => setToDelete(u)}
                    aria-label={`删除成员 ${u.username}`}
                    title={self ? '不能删除当前登录的账号' : '删除成员'}
                  >
                    <Trash2 size={17} />
                  </button>
                </div>
              );
            })}
          </div>
        )}
      </section>

      <Modal
        open={!!toDelete}
        title="删除成员"
        onClose={() => !deleting && setToDelete(null)}
        footer={
          <>
            <button type="button" className="btn btn-secondary" onClick={() => setToDelete(null)} disabled={deleting}>
              取消
            </button>
            <button type="button" className="btn btn-danger" onClick={() => void doDelete()} disabled={deleting}>
              {deleting ? <Spinner size={15} /> : <Trash2 size={15} />} 确认删除
            </button>
          </>
        }
      >
        <p>
          确定删除成员「{toDelete?.display_name || toDelete?.username}」吗？该成员的登录会话和播放进度会一并删除，此操作无法撤销。
        </p>
      </Modal>
    </div>
  );
}
