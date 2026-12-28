import { useEffect, type ReactNode } from 'react';
import { NavLink, useLocation, useNavigate } from 'react-router-dom';
import { AnimatePresence, motion, useReducedMotion } from 'motion/react';
import {
  AudioLines, Disc3, Folder, House, LogOut, Mic2, Music2, Search, Settings, UserRound, X,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { avatarGradient, initials } from '../lib/format';
import { LogoMark, Wordmark } from './Logo';
import { Menu } from './Menu';

interface NavItem {
  to: string;
  label: string;
  icon: ReactNode;
  end?: boolean;
}

const discoverNav: NavItem[] = [
  { to: '/', label: '首页', icon: <House size={19} />, end: true },
  { to: '/search', label: '搜索', icon: <Search size={19} /> },
];

const libraryNav: NavItem[] = [
  { to: '/folders', label: '文件夹', icon: <Folder size={19} /> },
  { to: '/songs', label: '歌曲', icon: <Music2 size={19} /> },
  { to: '/artists', label: '歌手', icon: <Mic2 size={19} /> },
  { to: '/albums', label: '专辑', icon: <Disc3 size={19} /> },
  { to: '/genres', label: '风格', icon: <AudioLines size={19} /> },
];

function SidebarContent({ onNavigate, onCloseMobile }: { onNavigate?: () => void; onCloseMobile?: () => void }) {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();

  const renderNav = (items: NavItem[]) => items.map((item) => {
    const active = item.end ? location.pathname === item.to : location.pathname === item.to || location.pathname.startsWith(`${item.to}/`);
    return (
      <NavLink
        key={item.to}
        to={item.to}
        end={item.end}
        onClick={onNavigate}
        className={`nav-item ${active ? 'is-active' : ''}`}
        aria-current={active ? 'page' : undefined}
      >
        <span className="nav-item__icon">{item.icon}</span>
        <span>{item.label}</span>
      </NavLink>
    );
  });

  if (!user) return null;

  return (
    <div className="sidebar__inner">
      <div className="sidebar__brand">
        <NavLink to="/" className="brand-link" onClick={onNavigate} aria-label="Lyra 首页">
          <Wordmark />
        </NavLink>
        {onCloseMobile && (
          <button type="button" className="icon-btn icon-btn--sm sidebar__close" onClick={onCloseMobile} aria-label="关闭菜单">
            <X size={19} />
          </button>
        )}
      </div>

      <nav className="sidebar__nav" aria-label="主导航">
        <div className="nav-group">
          <div className="nav-label">发现</div>
          {renderNav(discoverNav)}
        </div>
        <div className="nav-group">
          <div className="nav-label">音乐库</div>
          {renderNav(libraryNav)}
        </div>
        {user.role === 'admin' && (
          <div className="nav-group">
            <div className="nav-label">管理</div>
            {renderNav([{ to: '/settings', label: '设置', icon: <Settings size={19} /> }])}
          </div>
        )}
      </nav>

      <div className="sidebar__footer">
        <div className="sidebar-user">
          <NavLink to="/me" className="sidebar-user__main" onClick={onNavigate} aria-label="我的主页">
            <span className="avatar avatar--sm" style={{ background: avatarGradient(user.avatar_hue) }} aria-hidden="true">
              {initials(user.display_name)}
            </span>
            <span className="sidebar-user__text">
              <span className="sidebar-user__name">{user.display_name}</span>
              <span className="sidebar-user__role">{user.role === 'admin' ? '管理员' : '家庭成员'}</span>
            </span>
          </NavLink>
          <Menu
            label="账号菜单"
            align="start"
            button={<UserRound size={18} />}
            items={[
              { label: '我的主页', icon: <UserRound size={16} />, onClick: () => navigate('/me') },
              { label: '退出登录', icon: <LogOut size={16} />, danger: true, separatorBefore: true, onClick: () => void logout() },
            ]}
          />
        </div>
        <div className="sidebar-note">
          <LogoMark size={14} />
          <span>音乐只在扫描与播放时读取</span>
        </div>
      </div>
    </div>
  );
}

export function Sidebar({ mobileOpen, onCloseMobile }: { mobileOpen: boolean; onCloseMobile: () => void }) {
  const reduce = useReducedMotion();
  useEffect(() => {
    if (!mobileOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onCloseMobile();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [mobileOpen, onCloseMobile]);

  return (
    <>
      <aside className="sidebar" aria-label="侧边栏">
        <SidebarContent />
      </aside>
      <AnimatePresence>
        {mobileOpen && (
          <div className="mobile-nav-layer">
            <motion.div
              className="mobile-nav-scrim"
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={{ duration: 0.2 }}
              onClick={onCloseMobile}
            />
            <motion.aside
              className="mobile-nav"
              aria-label="导航菜单"
              initial={reduce ? { opacity: 0 } : { x: '-100%' }}
              animate={reduce ? { opacity: 1 } : { x: 0 }}
              exit={reduce ? { opacity: 0 } : { x: '-100%' }}
              transition={reduce ? { duration: 0.15 } : { type: 'spring', bounce: 0.05, duration: 0.4 }}
            >
              <SidebarContent onNavigate={onCloseMobile} onCloseMobile={onCloseMobile} />
            </motion.aside>
          </div>
        )}
      </AnimatePresence>
    </>
  );
}
