import { lazy, Suspense } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ThemeProvider } from './context/ThemeContext';
import { ToastProvider } from './context/ToastContext';
import { PlayerProvider } from './context/PlayerContext';
import AppShell from './components/AppShell';
import LoginPage from './pages/LoginPage';
import HomePage from './pages/HomePage';
import BrowsePage from './pages/BrowsePage';
import PlaylistPage from './pages/PlaylistPage';
import { LogoMark } from './components/Logo';

// The video player (with its subtitle machinery) and the settings area are
// only downloaded when opened, keeping the first load on NAS / mobile small.
const WatchPage = lazy(() => import('./pages/WatchPage'));
const SettingsPage = lazy(() => import('./pages/SettingsPage'));

function Splash() {
  return (
    <div className="splash" aria-busy="true">
      <LogoMark size={56} />
      <span className="splash-bar" aria-hidden="true">
        <i />
      </span>
    </div>
  );
}

function PageFallback() {
  return (
    <div className="page-loading">
      <span className="splash-bar" aria-hidden="true">
        <i />
      </span>
    </div>
  );
}

function Routed() {
  const { loading, user } = useAuth();
  if (loading) return <Splash />;
  if (!user) return <LoginPage />;
  return (
    <PlayerProvider>
      <Suspense fallback={<PageFallback />}>
        <Routes>
          <Route path="/watch/:id" element={<WatchPage />} />
          <Route element={<AppShell />}>
            <Route path="/" element={<HomePage />} />
            <Route path="/browse/:library" element={<BrowsePage />} />
            <Route path="/playlist/:library" element={<PlaylistPage />} />
            <Route path="/settings" element={<SettingsPage />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Route>
        </Routes>
      </Suspense>
    </PlayerProvider>
  );
}

export default function App() {
  return (
    <ThemeProvider>
      <ToastProvider>
        <AuthProvider>
          <Routed />
        </AuthProvider>
      </ToastProvider>
    </ThemeProvider>
  );
}
