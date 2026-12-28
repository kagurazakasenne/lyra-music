import { useLocation, useNavigate } from 'react-router-dom';
import { Menu as MenuIcon, Moon, Search, Sun } from 'lucide-react';
import { useTheme } from '../context/ThemeContext';

function sectionTitle(pathname: string): string {
  if (pathname === '/') return '首页';
  if (pathname.startsWith('/folders')) return '文件夹';
  if (pathname.startsWith('/songs')) return '歌曲';
  if (pathname.startsWith('/artists')) return '歌手';
  if (pathname.startsWith('/albums')) return '专辑';
  if (pathname.startsWith('/genres')) return '风格';
  if (pathname.startsWith('/search')) return '搜索';
  if (pathname.startsWith('/me')) return '我的主页';
  return 'Lyra';
}

export function TopBar({ onOpenMobileNav }: { onOpenMobileNav: () => void }) {
  const { theme, toggleTheme } = useTheme();
  const location = useLocation();
  const navigate = useNavigate();

  return (
    <header className="topbar">
      <div className="topbar__left">
        <button type="button" className="icon-btn topbar__menu" onClick={onOpenMobileNav} aria-label="打开导航菜单">
          <MenuIcon size={20} />
        </button>
        <span className="topbar__title">{sectionTitle(location.pathname)}</span>
      </div>
      <div className="topbar__right">
        <button type="button" className="icon-btn topbar__search" onClick={() => navigate('/search')} aria-label="搜索" title="搜索">
          <Search size={19} />
        </button>
        <button
          type="button"
          className="icon-btn theme-toggle"
          onClick={toggleTheme}
          aria-label={theme === 'dark' ? '切换到浅色主题' : '切换到深色主题'}
          title={theme === 'dark' ? '切换到浅色主题' : '切换到深色主题'}
        >
          {theme === 'dark' ? <Sun size={19} /> : <Moon size={19} />}
        </button>
      </div>
    </header>
  );
}
