import { useEffect } from 'react';
import { NavLink, Outlet, useLocation } from 'react-router-dom';
import { Film, Headphones, Home, LogOut, Moon, Settings, Sun, Tv, UserRound } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { useTheme } from '../context/ThemeContext';
import { usePlayer } from '../context/PlayerContext';
import { LogoMark } from './Logo';
import AudioPlayer from './AudioPlayer';

const NAV = [
  { to: '/', label: '首页', icon: Home, end: true },
  { to: '/browse/movies', label: '电影', icon: Film, end: false },
  { to: '/browse/series', label: '剧集', icon: Tv, end: false },
  { to: '/browse/audiobooks', label: '有声书', icon: Headphones, end: false },
];

export default function AppShell() {
  const { user, logout } = useAuth();
  const { resolved, toggle } = useTheme();
  const player = usePlayer();
  const location = useLocation();
  const isAdmin = user?.role === 'admin';
  const initial = (user?.display_name || user?.username || 'V').trim().slice(0, 1).toUpperCase();

  const settingsItem = isAdmin
    ? { to: '/settings', label: '设置', icon: Settings }
    : { to: '/settings', label: '我的', icon: UserRound };
  const SettingsIcon = settingsItem.icon;

  // Pages remount per route; start each one at the top like a native app.
  useEffect(() => {
    window.scrollTo(0, 0);
  }, [location.pathname, location.search]);

  return (
    <div className={`shell ${player.active ? 'has-player' : ''}`}>
      <aside className="sidebar">
        <div className="sidebar-brand">
          <LogoMark size={34} />
          <div className="sidebar-brand-text">
            <strong>Vega</strong>
            <small>影视 · 有声书</small>
          </div>
        </div>

        <nav className="sidebar-nav" aria-label="主导航">
          {NAV.map((item) => (
            <NavLink key={item.to} to={item.to} end={item.end} className={({ isActive }) => `nav-item ${isActive ? 'is-active' : ''}`}>
              <item.icon size={19} />
              <span>{item.label}</span>
            </NavLink>
          ))}
        </nav>

        <div className="sidebar-spacer" />

        <div className="sidebar-foot">
          <NavLink to={settingsItem.to} className={({ isActive }) => `nav-item ${isActive ? 'is-active' : ''}`}>
            <SettingsIcon size={19} />
            <span>{settingsItem.label}</span>
          </NavLink>
          <button type="button" className="nav-item nav-button" onClick={toggle}>
            {resolved === 'dark' ? <Sun size={19} /> : <Moon size={19} />}
            <span>{resolved === 'dark' ? '切换到浅色' : '切换到深色'}</span>
          </button>
          <div className="sidebar-user">
            <span className="avatar" aria-hidden="true">
              {initial}
            </span>
            <div className="sidebar-user-text">
              <strong>{user?.display_name || user?.username}</strong>
              <small>{isAdmin ? '管理员' : '成员'}</small>
            </div>
            <button type="button" className="icon-btn" onClick={() => void logout()} aria-label="退出登录" title="退出登录">
              <LogOut size={18} />
            </button>
          </div>
        </div>
      </aside>

      <header className="mobile-top">
        <div className="mobile-brand">
          <LogoMark size={28} />
          <strong>Vega</strong>
        </div>
        <button type="button" className="icon-btn" onClick={toggle} aria-label="切换深浅色">
          {resolved === 'dark' ? <Sun size={20} /> : <Moon size={20} />}
        </button>
      </header>

      <main className="main" key={location.pathname}>
        <Outlet />
      </main>

      <AudioPlayer />

      <nav className="tabbar" aria-label="底部导航">
        {NAV.map((item) => (
          <NavLink key={item.to} to={item.to} end={item.end} className={({ isActive }) => `tab-item ${isActive ? 'is-active' : ''}`}>
            <item.icon size={21} />
            <span>{item.label}</span>
          </NavLink>
        ))}
        <NavLink to={settingsItem.to} className={({ isActive }) => `tab-item ${isActive ? 'is-active' : ''}`}>
          <SettingsIcon size={21} />
          <span>{settingsItem.label}</span>
        </NavLink>
      </nav>
    </div>
  );
}
