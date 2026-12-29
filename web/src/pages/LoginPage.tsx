import { useState, type FormEvent } from 'react';
import { AlertCircle, Eye, EyeOff, Moon, ShieldCheck, Sun } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { useTheme } from '../context/ThemeContext';
import { ApiError } from '../api';
import { LogoMark } from '../components/Logo';
import { Spinner } from '../components/Progress';

export default function LoginPage() {
  const { setupRequired, login, setup } = useAuth();
  const { resolved, toggle } = useTheme();
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [showPwd, setShowPwd] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const isSetup = setupRequired;

  const onSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setError('');
    const u = username.trim();
    if (!u) {
      setError('请输入用户名');
      return;
    }
    if (!password) {
      setError('请输入密码');
      return;
    }
    if (isSetup) {
      if (password.length < 10) {
        setError('密码至少需要 10 个字符');
        return;
      }
      if (password !== confirm) {
        setError('两次输入的密码不一致');
        return;
      }
    }
    setBusy(true);
    try {
      if (isSetup) {
        await setup(u, password, displayName.trim() || u);
      } else {
        await login(u, password);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '操作失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth">
      <div className="auth-glow auth-glow-a" aria-hidden="true" />
      <div className="auth-glow auth-glow-b" aria-hidden="true" />
      <button type="button" className="icon-btn auth-theme" onClick={toggle} aria-label="切换深浅色">
        {resolved === 'dark' ? <Sun size={20} /> : <Moon size={20} />}
      </button>

      <form className="auth-card" onSubmit={onSubmit} noValidate>
        <div className="auth-brand">
          <LogoMark size={64} />
          <div>
            <h1>Vega</h1>
            <p>电影 · 剧集 · 有声书</p>
          </div>
        </div>

        <h2>{isSetup ? '创建管理员账号' : '欢迎回来'}</h2>
        <p className="auth-sub">
          {isSetup ? '第一次使用 Vega，先为这台 NAS 创建一个管理员。' : '登录后继续观看与收听，进度会从上次停下的地方接着来。'}
        </p>

        {error && (
          <div className="alert alert-error" role="alert">
            <AlertCircle size={17} />
            <span>{error}</span>
          </div>
        )}

        <label className="field">
          <span>用户名</span>
          <input
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            autoComplete="username"
            autoCapitalize="none"
            spellCheck={false}
            placeholder={isSetup ? '例如 admin' : ''}
            autoFocus
          />
        </label>

        {isSetup && (
          <label className="field">
            <span>显示名称（可选）</span>
            <input value={displayName} onChange={(e) => setDisplayName(e.target.value)} placeholder="家人看到的名字" maxLength={40} />
          </label>
        )}

        <label className="field">
          <span>密码</span>
          <div className="field-pwd">
            <input
              type={showPwd ? 'text' : 'password'}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              autoComplete={isSetup ? 'new-password' : 'current-password'}
              placeholder={isSetup ? '至少 10 个字符' : ''}
            />
            <button type="button" className="icon-btn" onClick={() => setShowPwd((v) => !v)} aria-label={showPwd ? '隐藏密码' : '显示密码'}>
              {showPwd ? <EyeOff size={18} /> : <Eye size={18} />}
            </button>
          </div>
        </label>

        {isSetup && (
          <label className="field">
            <span>确认密码</span>
            <input type={showPwd ? 'text' : 'password'} value={confirm} onChange={(e) => setConfirm(e.target.value)} autoComplete="new-password" placeholder="再输入一次" />
          </label>
        )}

        <button type="submit" className="btn btn-primary btn-block" disabled={busy}>
          {busy ? <Spinner size={18} /> : null}
          {busy ? '请稍候…' : isSetup ? '创建并进入' : '登录'}
        </button>

        <div className="auth-note">
          <ShieldCheck size={15} />
          <span>账号与进度只保存在你的 NAS 上；密码使用 Argon2id 加密存储。</span>
        </div>
      </form>
    </div>
  );
}
