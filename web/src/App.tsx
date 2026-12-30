import { lazy, Suspense, useEffect, useState } from 'react';
import { Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ThemeProvider } from './context/ThemeContext';
import { ToastProvider } from './context/ToastContext';
import { FavoritesProvider } from './context/FavoritesContext';
import { PlayerProvider } from './context/PlayerContext';
import { Sidebar } from './components/Sidebar';
import { TopBar } from './components/TopBar';
import { PlayerBar } from './components/PlayerBar';
import { NowPlaying, type NowPlayingTab } from './components/NowPlaying';
import { QueuePanel } from './components/QueuePanel';
import { FavoritePickerHost } from './components/CategoryPicker';
import { LogoMark } from './components/Logo';
import { LoginPage } from './pages/LoginPage';
import { HomePage } from './pages/HomePage';
import { FolderPage } from './pages/FolderPage';
import { SongsPage } from './pages/SongsPage';
import { AlbumsPage } from './pages/AlbumsPage';
import { AlbumPage } from './pages/AlbumPage';
import { ArtistsPage } from './pages/ArtistsPage';
import { ArtistPage } from './pages/ArtistPage';
import { GenresPage } from './pages/GenresPage';
import { GenrePage } from './pages/GenrePage';
import { SearchPage } from './pages/SearchPage';
import { ProfilePage } from './pages/ProfilePage';

// Admin-only screen: keep it out of the main bundle.
const SettingsPage = lazy(() => import('./pages/SettingsPage').then((m) => ({ default: m.SettingsPage })));

function Splash() {
  return (
    <div className="splash" aria-label="正在加载">
      <LogoMark size={52} />
      <span className="splash__name">Lyra</span>
    </div>
  );
}

function AppShell() {
  const navigate = useNavigate();
  const location = useLocation();
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [nowOpen, setNowOpen] = useState(false);
  const [nowTab, setNowTab] = useState<NowPlayingTab>('lyrics');
  const [queueOpen, setQueueOpen] = useState(false);

  useEffect(() => {
    window.scrollTo(0, 0);
  }, [location.pathname]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        navigate('/search?focus=1');
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [navigate]);

  const openNowPlaying = (tab?: NowPlayingTab) => {
    if (tab) setNowTab(tab);
    setQueueOpen(false);
    setNowOpen(true);
  };

  return (
    <div className="app-shell">
      <Sidebar mobileOpen={mobileNavOpen} onCloseMobile={() => setMobileNavOpen(false)} />
      <div className="app-main">
        <TopBar onOpenMobileNav={() => setMobileNavOpen(true)} />
        <main className="app-content" id="main">
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/folders" element={<FolderPage />} />
            <Route path="/folders/:id" element={<FolderPage />} />
            <Route path="/songs" element={<SongsPage />} />
            <Route path="/albums" element={<AlbumsPage />} />
            <Route path="/albums/:id" element={<AlbumPage />} />
            <Route path="/artists" element={<ArtistsPage />} />
            <Route path="/artists/:id" element={<ArtistPage />} />
            <Route path="/genres" element={<GenresPage />} />
            <Route path="/genres/:id" element={<GenrePage />} />
            <Route path="/search" element={<SearchPage />} />
            <Route path="/me" element={<ProfilePage />} />
            <Route
              path="/settings"
              element={(
                <Suspense fallback={<div className="page"><div className="skeleton skeleton--title" /></div>}>
                  <SettingsPage />
                </Suspense>
              )}
            />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </main>
      </div>
      <PlayerBar onOpenNowPlaying={openNowPlaying} onOpenQueue={() => setQueueOpen((v) => !v)} />
      <NowPlaying open={nowOpen} tab={nowTab} onTabChange={setNowTab} onClose={() => setNowOpen(false)} />
      <QueuePanel open={queueOpen} onClose={() => setQueueOpen(false)} />
      <FavoritePickerHost />
    </div>
  );
}

function AuthenticatedApp() {
  return (
    <FavoritesProvider>
      <PlayerProvider>
        <AppShell />
      </PlayerProvider>
    </FavoritesProvider>
  );
}

function Gate() {
  const { ready, user } = useAuth();
  if (!ready) return <Splash />;
  if (!user) return <LoginPage />;
  return <AuthenticatedApp />;
}

export default function App() {
  return (
    <ThemeProvider>
      <ToastProvider>
        <AuthProvider>
          <Gate />
        </AuthProvider>
      </ToastProvider>
    </ThemeProvider>
  );
}
