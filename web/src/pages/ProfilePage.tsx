import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import {
  CalendarDays, Check, FolderOpen, Heart, Headphones, Inbox, KeyRound, LoaderCircle, MoreHorizontal, Pencil, Plus, ShieldCheck, Trash2, Users,
} from 'lucide-react';
import { api } from '../api';
import type { Album, FavoriteCategory, FavoriteKind, Folder, ProfileResponse, User, UserStats } from '../types';
import { useAuth } from '../context/AuthContext';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import { useFavorites } from '../context/FavoritesContext';
import { avatarGradient, formatDate, initials } from '../lib/format';
import { Artwork } from '../components/Artwork';
import { PlayActions } from '../components/PlayActions';
import { TrackTable } from '../components/TrackTable';
import { AlbumCard, ArtistCard, FolderCard } from '../components/Cards';
import { SectionHeader } from '../components/SectionHeader';
import { EmptyState } from '../components/EmptyState';
import { Menu } from '../components/Menu';
import { Modal } from '../components/Modal';
import { CategoryPicker, categoryDisplayName, splitCategories } from '../components/CategoryPicker';

const HUES = [14, 28, 44, 92, 152, 190, 218, 264, 304, 338];

function EditProfileModal({ open, onClose, user, onSaved }: { open: boolean; onClose: () => void; user: User; onSaved: (u: User) => void }) {
  const { success } = useToast();
  const [name, setName] = useState(user.display_name);
  const [bio, setBio] = useState(user.bio);
  const [hue, setHue] = useState(user.avatar_hue);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (open) {
      setName(user.display_name);
      setBio(user.bio);
      setHue(user.avatar_hue);
      setError('');
    }
  }, [open, user]);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim()) {
      setError('显示名称不能为空');
      return;
    }
    setBusy(true);
    setError('');
    try {
      const res = await api<{ user: User }>('/me', { method: 'PATCH', body: { display_name: name.trim(), bio: bio.trim(), avatar_hue: hue } });
      onSaved(res.user);
      success('个人主页已更新');
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal open={open} onClose={onClose} title="编辑个人主页" description="这些信息只保存在你的家庭服务器上。" size="sm">
      <form className="form-stack" onSubmit={submit}>
        <div className="profile-preview">
          <span className="avatar avatar--lg" style={{ background: avatarGradient(hue) }}>{initials(name || user.username)}</span>
          <div>
            <strong>{name || '你的名字'}</strong>
            <span>@{user.username}</span>
          </div>
        </div>
        <label className="field">
          <span className="field__label">显示名称</span>
          <div className="field__control">
            <input type="text" value={name} onChange={(e) => setName(e.target.value)} maxLength={40} placeholder="显示名称" data-autofocus />
          </div>
        </label>
        <label className="field">
          <span className="field__label">个人简介 <em>{bio.length}/300</em></span>
          <div className="field__control field__control--textarea">
            <textarea value={bio} onChange={(e) => setBio(e.target.value)} maxLength={300} rows={3} placeholder="写一句关于音乐的话…" />
          </div>
        </label>
        <div className="field">
          <span className="field__label">头像色调</span>
          <div className="hue-picker" role="radiogroup" aria-label="头像色调">
            {HUES.map((h) => (
              <button
                key={h}
                type="button"
                role="radio"
                aria-checked={hue === h}
                aria-label={`色调 ${h}`}
                className={`hue-dot ${hue === h ? 'is-active' : ''}`}
                style={{ background: avatarGradient(h) }}
                onClick={() => setHue(h)}
              >
                {hue === h && <Check size={16} />}
              </button>
            ))}
          </div>
        </div>
        {error && <div className="inline-error" role="alert">{error}</div>}
        <div className="form-actions">
          <button type="button" className="btn btn--secondary" onClick={onClose}>取消</button>
          <button type="submit" className="btn btn--primary" disabled={busy}>{busy && <LoaderCircle size={16} className="spin" />} 保存</button>
        </div>
      </form>
    </Modal>
  );
}

function PasswordModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { success } = useToast();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (open) {
      setCurrent(''); setNext(''); setConfirm(''); setError('');
    }
  }, [open]);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (next.length < 10) {
      setError('新密码至少需要 10 个字符');
      return;
    }
    if (next !== confirm) {
      setError('两次输入的新密码不一致');
      return;
    }
    setBusy(true);
    setError('');
    try {
      await api<void>('/auth/change-password', { method: 'POST', body: { current_password: current, new_password: next } });
      success('密码已更新，其他设备已退出登录');
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : '修改密码失败');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal open={open} onClose={onClose} title="修改密码" description="修改后，除当前设备外的其他登录会话都会失效。" size="sm">
      <form className="form-stack" onSubmit={submit}>
        <label className="field">
          <span className="field__label">当前密码</span>
          <div className="field__control">
            <input type="password" value={current} onChange={(e) => setCurrent(e.target.value)} autoComplete="current-password" placeholder="输入当前密码" data-autofocus />
          </div>
        </label>
        <label className="field">
          <span className="field__label">新密码</span>
          <div className="field__control">
            <input type="password" value={next} onChange={(e) => setNext(e.target.value)} autoComplete="new-password" placeholder="至少 10 个字符" />
          </div>
        </label>
        <label className="field">
          <span className="field__label">确认新密码</span>
          <div className="field__control">
            <input type="password" value={confirm} onChange={(e) => setConfirm(e.target.value)} autoComplete="new-password" placeholder="再输入一次新密码" />
          </div>
        </label>
        <div className="form-note"><ShieldCheck size={15} /> 密码使用 Argon2id（64 MiB 内存、3 轮、4 线程）加盐哈希保存。</div>
        {error && <div className="inline-error" role="alert">{error}</div>}
        <div className="form-actions">
          <button type="button" className="btn btn--secondary" onClick={onClose}>取消</button>
          <button type="submit" className="btn btn--primary" disabled={busy || !current}>{busy && <LoaderCircle size={16} className="spin" />} 更新密码</button>
        </div>
      </form>
    </Modal>
  );
}

function MembersModal({ open, onClose, currentUser }: { open: boolean; onClose: () => void; currentUser: User }) {
  const { success, error: toastError } = useToast();
  const [users, setUsers] = useState<User[]>([]);
  const [loading, setLoading] = useState(false);
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [role, setRole] = useState<'member' | 'admin'>('member');
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState('');
  const [confirmId, setConfirmId] = useState<number | null>(null);
  const [deletingId, setDeletingId] = useState<number | null>(null);

  const loadUsers = useCallback(async () => {
    setLoading(true);
    try {
      const res = await api<{ users: User[] }>('/users');
      setUsers(res.users);
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法读取成员');
    } finally {
      setLoading(false);
    }
  }, [toastError]);

  useEffect(() => {
    if (open) {
      setConfirmId(null);
      setFormError('');
      void loadUsers();
    }
  }, [open, loadUsers]);

  const addUser = async (e: FormEvent) => {
    e.preventDefault();
    setFormError('');
    const u = username.trim();
    if (!/^[a-zA-Z0-9][a-zA-Z0-9_.-]{2,31}$/.test(u)) {
      setFormError('用户名需为 3–32 位字母、数字、点、下划线或连字符');
      return;
    }
    if (password.length < 10) {
      setFormError('初始密码至少需要 10 个字符');
      return;
    }
    setBusy(true);
    try {
      await api<{ user: User }>('/users', { method: 'POST', body: { username: u, password, display_name: displayName.trim() || u, role } });
      success(`已添加成员 ${displayName.trim() || u}`);
      setUsername(''); setDisplayName(''); setPassword(''); setRole('member');
      await loadUsers();
    } catch (err) {
      setFormError(err instanceof Error ? err.message : '创建成员失败');
    } finally {
      setBusy(false);
    }
  };

  const removeUser = async (id: number) => {
    setDeletingId(id);
    try {
      await api<void>(`/users/${id}`, { method: 'DELETE' });
      success('成员已删除');
      setConfirmId(null);
      await loadUsers();
    } catch (e) {
      toastError(e instanceof Error ? e.message : '删除失败');
    } finally {
      setDeletingId(null);
    }
  };

  return (
    <Modal open={open} onClose={onClose} title="家庭成员" description="每个成员拥有独立的收藏、最近播放与个人主页。" size="md">
      <div className="members-list">
        {loading && users.length === 0 && <div className="info-loading">正在读取成员…</div>}
        {users.map((u) => (
          <div key={u.id} className="member-row">
            <span className="avatar avatar--sm" style={{ background: avatarGradient(u.avatar_hue) }}>{initials(u.display_name)}</span>
            <div className="member-row__text">
              <strong>{u.display_name} {u.id === currentUser.id && <em>当前账号</em>}</strong>
              <span>@{u.username} · {u.role === 'admin' ? '管理员' : '家庭成员'}</span>
            </div>
            {u.id !== currentUser.id && (
              confirmId === u.id ? (
                <div className="member-row__confirm">
                  <button type="button" className="btn btn--danger btn--sm" disabled={deletingId === u.id} onClick={() => void removeUser(u.id)}>
                    {deletingId === u.id ? <LoaderCircle size={14} className="spin" /> : null} 确认删除
                  </button>
                  <button type="button" className="btn btn--ghost btn--sm" onClick={() => setConfirmId(null)}>取消</button>
                </div>
              ) : (
                <button type="button" className="icon-btn icon-btn--sm" onClick={() => setConfirmId(u.id)} aria-label={`删除 ${u.display_name}`} title="删除成员">
                  <Trash2 size={16} />
                </button>
              )
            )}
          </div>
        ))}
      </div>

      <div className="members-add">
        <div className="info-section__title"><Plus size={15} /> 添加成员</div>
        <form className="form-stack" onSubmit={addUser}>
          <div className="form-grid">
            <label className="field">
              <span className="field__label">用户名</span>
              <div className="field__control"><input type="text" value={username} onChange={(e) => setUsername(e.target.value)} placeholder="例如 lina" autoComplete="off" /></div>
            </label>
            <label className="field">
              <span className="field__label">显示名称</span>
              <div className="field__control"><input type="text" value={displayName} onChange={(e) => setDisplayName(e.target.value)} placeholder="可选" autoComplete="off" /></div>
            </label>
            <label className="field">
              <span className="field__label">初始密码</span>
              <div className="field__control"><input type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="至少 10 个字符" autoComplete="new-password" /></div>
            </label>
            <label className="field">
              <span className="field__label">角色</span>
              <div className="field__control">
                <select value={role} onChange={(e) => setRole(e.target.value as 'member' | 'admin')}>
                  <option value="member">家庭成员</option>
                  <option value="admin">管理员</option>
                </select>
              </div>
            </label>
          </div>
          {formError && <div className="inline-error" role="alert">{formError}</div>}
          <div className="form-actions">
            <button type="submit" className="btn btn--primary" disabled={busy}>{busy && <LoaderCircle size={16} className="spin" />} 添加成员</button>
          </div>
        </form>
      </div>
    </Modal>
  );
}

function ProfileHeader({ user, stats, onEdit, onPassword, onMembers }: { user: User; stats: UserStats; onEdit: () => void; onPassword: () => void; onMembers: () => void }) {
  return (
    <section className="profile-hero">
      <div className="profile-banner" style={{ background: `linear-gradient(120deg, hsl(${user.avatar_hue} 66% 52%) 0%, hsl(${(user.avatar_hue + 36) % 360} 62% 38%) 100%)` }}>
        <span className="profile-banner__ring profile-banner__ring--a" />
        <span className="profile-banner__ring profile-banner__ring--b" />
      </div>
      <div className="profile-body">
        <span className="avatar avatar--xl profile-avatar" style={{ background: avatarGradient(user.avatar_hue) }}>{initials(user.display_name)}</span>
        <div className="profile-main">
          <div className="profile-title-row">
            <div>
              <div className="eyebrow">个人主页</div>
              <h1 className="profile-name">{user.display_name}</h1>
              <p className="profile-handle">@{user.username} · {user.role === 'admin' ? '管理员' : '家庭成员'}</p>
            </div>
            <div className="profile-actions">
              <button type="button" className="btn btn--primary" onClick={onEdit}><Pencil size={16} /> 编辑主页</button>
              <button type="button" className="btn btn--secondary" onClick={onPassword}><KeyRound size={16} /> 修改密码</button>
              {user.role === 'admin' && <button type="button" className="btn btn--secondary" onClick={onMembers}><Users size={16} /> 成员管理</button>}
            </div>
          </div>
          <p className={`profile-bio ${user.bio ? '' : 'is-empty'}`}>{user.bio || '还没有个人简介。点击「编辑主页」，写一句关于音乐的话，或换一个头像色调。'}</p>
          <div className="profile-stats">
            <div><Heart size={16} /><strong>{stats.favorites}</strong><span>收藏歌曲</span></div>
            <div><Headphones size={16} /><strong>{stats.plays}</strong><span>累计播放</span></div>
            <div><CalendarDays size={16} /><strong>{formatDate(user.created_at)}</strong><span>加入 Lyra</span></div>
          </div>
        </div>
      </div>
    </section>
  );
}

function CategoryNameModal({
  open, mode, initialName, onClose, onSubmit,
}: {
  open: boolean;
  mode: 'create' | 'rename';
  initialName: string;
  onClose: () => void;
  onSubmit: (name: string) => Promise<void>;
}) {
  const [name, setName] = useState(initialName);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (open) {
      setName(initialName);
      setError('');
      setBusy(false);
    }
  }, [open, initialName]);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const trimmed = name.trim();
    if (!trimmed) {
      setError('分类名称不能为空');
      return;
    }
    setBusy(true);
    setError('');
    try {
      await onSubmit(trimmed);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      open={open}
      onClose={onClose}
      title={mode === 'create' ? '新建收藏分类' : '重命名分类'}
      description="用分类整理收藏的歌曲、整张专辑和整个文件夹，只有你自己能看到。"
      size="sm"
    >
      <form className="form-stack" onSubmit={submit}>
        <label className="field">
          <span className="field__label">分类名称 <em>{name.trim().length}/24</em></span>
          <div className="field__control">
            <input
              type="text"
              value={name}
              onChange={(e) => setName(e.target.value)}
              maxLength={24}
              placeholder="例如：深夜循环、华语经典"
              data-autofocus
            />
          </div>
        </label>
        {error && <div className="inline-error" role="alert">{error}</div>}
        <div className="form-actions">
          <button type="button" className="btn btn--secondary" onClick={onClose}>取消</button>
          <button type="submit" className="btn btn--primary" disabled={busy || !name.trim()}>
            {busy && <LoaderCircle size={16} className="spin" />}
            {mode === 'create' ? '创建分类' : '保存名称'}
          </button>
        </div>
      </form>
    </Modal>
  );
}

function DeleteCategoryModal({
  target, defaultName, onClose, onConfirm,
}: {
  target: FavoriteCategory | null;
  defaultName: string;
  onClose: () => void;
  onConfirm: () => Promise<void>;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (target) {
      setBusy(false);
      setError('');
    }
  }, [target]);

  const confirm = async () => {
    setBusy(true);
    setError('');
    try {
      await onConfirm();
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : '删除失败');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal open={!!target} onClose={onClose} title="删除收藏分类" size="sm">
      <div className="form-stack">
        <p className="confirm-text">
          确定删除分类「<strong>{target?.name}</strong>」吗？分类里的 {target?.item_count ?? 0} 项收藏不会被删除，只会回到「{defaultName}」。
        </p>
        {error && <div className="inline-error" role="alert">{error}</div>}
        <div className="form-actions">
          <button type="button" className="btn btn--secondary" onClick={onClose}>取消</button>
          <button type="button" className="btn btn--danger" disabled={busy} onClick={() => void confirm()}>
            {busy && <LoaderCircle size={16} className="spin" />} 删除分类
          </button>
        </div>
      </div>
    </Modal>
  );
}

export function ProfilePage() {
  const { user, setUser } = useAuth();
  const player = usePlayer();
  const { success } = useToast();
  const {
    version: favVersion, categories,
    favoriteAlbum, toggleAlbumFavorite, toggleFolderFavorite,
    createCategory, renameCategory, deleteCategory,
  } = useFavorites();
  const [data, setData] = useState<ProfileResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [fatal, setFatal] = useState<string | null>(null);
  const [editOpen, setEditOpen] = useState(false);
  const [pwdOpen, setPwdOpen] = useState(false);
  const [membersOpen, setMembersOpen] = useState(false);
  const [filter, setFilter] = useState<'all' | number>('all');
  const [createOpen, setCreateOpen] = useState(false);
  const [renameTarget, setRenameTarget] = useState<FavoriteCategory | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<FavoriteCategory | null>(null);
  const [pickerTarget, setPickerTarget] = useState<{ kind: FavoriteKind; id: number; title: string; categoryId: number | null } | null>(null);
  const favRef = useRef(favVersion);

  const load = useCallback(async (silent = false) => {
    if (!silent) setLoading(true);
    try {
      const res = await api<ProfileResponse>('/me/profile');
      setData(res);
      setFatal(null);
    } catch (e) {
      if (!silent) setFatal(e instanceof Error ? e.message : '加载个人主页失败');
    } finally {
      if (!silent) setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    if (favRef.current !== favVersion) {
      favRef.current = favVersion;
      void load(true);
    }
  }, [favVersion, load]);

  useEffect(() => {
    if (typeof filter === 'number' && filter !== 0 && !categories.some((c) => c.id === filter)) {
      setFilter('all');
    }
  }, [categories, filter]);

  if (loading && !data) {
    return (
      <div className="page">
        <div className="skeleton skeleton--profile" />
        <div className="list-skeleton">{[0, 1, 2, 3].map((i) => <div key={i} className="skeleton skeleton--row" />)}</div>
      </div>
    );
  }

  if (fatal || !data || !user) {
    return (
      <div className="page">
        <EmptyState icon={<Users size={28} />} title="无法加载个人主页" description={fatal || '请稍后重试'} action={<button type="button" className="btn btn--primary" onClick={() => void load()}>重试</button>} />
      </div>
    );
  }

  const profileUser = data.user;
  const allTracks = data.tracks;
  const allAlbums = data.albums;
  const allFolders = data.folders ?? [];
  const totalCount = allTracks.length + allAlbums.length + allFolders.length;
  const { def: defaultCategory, custom: customCategories } = splitCategories(categories);
  const defaultName = defaultCategory?.name || '默认收藏夹';
  const inFilter = (categoryId?: number) => {
    if (filter === 'all') return true;
    return (categoryId ?? 0) === filter;
  };
  const tracks = allTracks.filter((t) => inFilter(t.category_id));
  const albums = allAlbums.filter((a) => inFilter(a.category_id));
  const folders = allFolders.filter((f) => inFilter(f.category_id));
  // Items without an explicit category_id live in the built-in default category (id 0).
  const defaultCount = allTracks.filter((t) => t.category_id == null).length
    + allAlbums.filter((a) => a.category_id == null).length
    + allFolders.filter((f) => f.category_id == null).length;
  const activeCategory = typeof filter === 'number' ? categories.find((c) => c.id === filter) ?? null : null;
  const activeCustom = activeCategory && activeCategory.id !== 0 && !activeCategory.is_default ? activeCategory : null;
  const filtering = filter !== 'all';
  const filteredEmpty = tracks.length === 0 && albums.length === 0 && folders.length === 0;
  const label = filter === 'all' ? '我的收藏' : `我的收藏 · ${activeCategory?.name ?? defaultName}`;

  const submitCreate = async (name: string) => {
    const cat = await createCategory(name);
    success(`已新建分类「${cat.name}」`);
    setFilter(cat.id);
  };

  const submitRename = async (name: string) => {
    if (!renameTarget) return;
    await renameCategory(renameTarget.id, name);
    success('分类已重命名');
  };

  const confirmDelete = async () => {
    if (!deleteTarget) return;
    await deleteCategory(deleteTarget.id);
    success(`分类已删除，收藏已回到「${defaultName}」`);
  };

  const toggleAlbum = async (album: Album) => {
    if (!album.favorite) {
      // Collected-by-hearts album: hearting it explicitly opens the category picker.
      favoriteAlbum(album);
      return;
    }
    const ok = await toggleAlbumFavorite(album);
    if (ok) success('已取消收藏专辑');
  };

  const toggleFolder = async (folder: Folder) => {
    const ok = await toggleFolderFavorite(folder);
    if (ok) success(folder.favorite ? '已取消收藏文件夹' : '已收藏整个文件夹');
  };

  const albumActions = (album: Album) => (
    <Menu
      label={`${album.title} 的更多操作`}
      button={<MoreHorizontal size={16} />}
      buttonClassName="icon-btn icon-btn--sm card-menu-btn"
      items={[
        {
          label: '移动到分类…',
          icon: <FolderOpen size={16} />,
          onClick: () => setPickerTarget({ kind: 'album', id: album.id, title: album.title, categoryId: album.category_id ?? null }),
        },
        {
          label: album.favorite ? '取消收藏专辑' : '收藏整张专辑',
          icon: <Heart size={16} fill={album.favorite ? 'currentColor' : 'none'} />,
          onClick: () => void toggleAlbum(album),
        },
      ]}
    />
  );

  const folderActions = (folder: Folder) => (
    <Menu
      label={`${folder.name} 的更多操作`}
      button={<MoreHorizontal size={16} />}
      buttonClassName="icon-btn icon-btn--sm card-menu-btn"
      items={[
        {
          label: '移动到分类…',
          icon: <FolderOpen size={16} />,
          onClick: () => setPickerTarget({ kind: 'folder', id: folder.id, title: folder.name, categoryId: folder.category_id ?? null }),
        },
        {
          label: '取消收藏文件夹',
          icon: <Heart size={16} fill="currentColor" />,
          onClick: () => void toggleFolder(folder),
        },
      ]}
    />
  );

  return (
    <div className="page profile-page">
      <ProfileHeader
        user={profileUser}
        stats={data.stats}
        onEdit={() => setEditOpen(true)}
        onPassword={() => setPwdOpen(true)}
        onMembers={() => setMembersOpen(true)}
      />

      <section className="detail-section fav-hub">
        <SectionHeader
          title="收藏分类"
          subtitle={filtering ? `正在查看「${activeCategory?.name ?? defaultName}」` : `共 ${totalCount} 项收藏，可按分类整理`}
          action={
            <button type="button" className="btn btn--secondary btn--sm" onClick={() => setCreateOpen(true)}>
              <Plus size={15} /> 新建分类
            </button>
          }
        />
        <div className="fav-cats" role="tablist" aria-label="收藏分类">
          <button
            type="button"
            role="tab"
            aria-selected={filter === 'all'}
            className={`fav-cat ${filter === 'all' ? 'is-active' : ''}`}
            onClick={() => setFilter('all')}
          >
            <span>全部</span><em>{totalCount}</em>
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={filter === 0}
            data-cat="default"
            className={`fav-cat fav-cat--default ${filter === 0 ? 'is-active' : ''}`}
            onClick={() => setFilter(0)}
          >
            <Inbox size={13} /><span>{defaultName}</span><em>{defaultCount}</em>
          </button>
          {customCategories.map((c) => (
            <button
              key={c.id}
              type="button"
              role="tab"
              aria-selected={filter === c.id}
              className={`fav-cat fav-cat--custom ${filter === c.id ? 'is-active' : ''}`}
              onClick={() => setFilter(c.id)}
            >
              <FolderOpen size={13} /><span>{c.name}</span><em>{c.item_count}</em>
            </button>
          ))}
        </div>
        {activeCustom && (
          <div className="fav-cat-tools">
            <button type="button" className="btn btn--ghost btn--sm" onClick={() => setRenameTarget(activeCustom)}>
              <Pencil size={14} /> 重命名
            </button>
            <button type="button" className="btn btn--ghost btn--sm fav-cat-tools__danger" onClick={() => setDeleteTarget(activeCustom)}>
              <Trash2 size={14} /> 删除分类
            </button>
          </div>
        )}
        {customCategories.length === 0 && (
          <p className="fav-hub__hint">
            还没有自建分类。收藏时没选分类的内容都会放进「{defaultName}」；也可以点「新建分类」，把收藏的歌曲、整张专辑或整个文件夹按心情再细分。
          </p>
        )}
      </section>

      {filtering && filteredEmpty ? (
        <EmptyState
          compact
          icon={<FolderOpen size={26} />}
          title={`「${activeCategory?.name ?? defaultName}」里还没有收藏`}
          description="在歌曲、专辑或文件夹的「⋯」菜单里选择「移动到分类…」，就能把收藏归到这里。"
        />
      ) : (
        <>
          {(!filtering || tracks.length > 0) && (
            <section className="detail-section">
              <SectionHeader
                title="收藏的歌曲"
                subtitle={`${tracks.length} 首`}
                action={
                  tracks.length > 0 ? (
                    <PlayActions
                      size="sm"
                      onOrder={() => player.playCollection(tracks, 0, { shuffle: false, label })}
                      onShuffle={() => player.playCollection(tracks, 0, { shuffle: true, label })}
                    />
                  ) : undefined
                }
              />
              {tracks.length > 0 ? (
                <TrackTable
                  tracks={tracks}
                  showAlbum
                  onPlay={(i) => player.playCollection(tracks, i, { shuffle: false, label })}
                />
              ) : (
                <EmptyState
                  compact
                  icon={<Heart size={26} />}
                  title="还没有收藏歌曲"
                  description="在任意歌曲旁点击心形图标，它就会出现在你的个人主页。"
                />
              )}
            </section>
          )}

          {(!filtering || albums.length > 0) && (
            <section className="detail-section">
              <SectionHeader title="收藏的专辑" subtitle={`${albums.length} 张`} />
              {albums.length > 0 ? (
                <div className="card-grid">
                  {albums.map((album) => (
                    <AlbumCard
                      key={album.id}
                      album={album}
                      actions={albumActions(album)}
                      badge={album.favorite ? <span className="cat-pill"><Inbox size={11} />{categoryDisplayName(categories, album.category_id)}</span> : undefined}
                    />
                  ))}
                </div>
              ) : (
                <EmptyState compact icon={<Artwork seed="empty-album" rounded="lg" size="sm" />} title="还没有收藏的专辑" description="在专辑页面点击「收藏整张专辑」，或收藏专辑里的任意一首歌，都会汇总到这里。" />
              )}
            </section>
          )}

          {(!filtering || folders.length > 0) && (
            <section className="detail-section">
              <SectionHeader title="收藏的文件夹" subtitle={`${folders.length} 个`} />
              {folders.length > 0 ? (
                <div className="card-grid">
                  {folders.map((folder) => (
                    <FolderCard
                      key={folder.id}
                      folder={folder}
                      actions={folderActions(folder)}
                      badge={<span className="cat-pill"><Inbox size={11} />{categoryDisplayName(categories, folder.category_id)}</span>}
                    />
                  ))}
                </div>
              ) : (
                <EmptyState compact icon={<FolderOpen size={26} />} title="还没有收藏的文件夹" description="在文件夹页面点击「收藏整个文件夹」，它会出现在这里，也会展示在首页。" />
              )}
            </section>
          )}

          {!filtering && (
            <section className="detail-section">
              <SectionHeader title="收藏的歌手" subtitle={`${data.artists.length} 位`} />
              {data.artists.length > 0 ? (
                <div className="card-grid card-grid--artists">
                  {data.artists.map((artist) => <ArtistCard key={artist.id} artist={artist} />)}
                </div>
              ) : (
                <EmptyState compact icon={<Users size={26} />} title="还没有收藏的歌手" description="收藏某位歌手的歌曲后，这里会自动汇总。" />
              )}
            </section>
          )}
        </>
      )}

      <p className="profile-note"><ShieldCheck size={15} /> 收藏、分类、最近播放与个人资料按账号隔离保存；其他成员看不到你的收藏。</p>

      <EditProfileModal
        open={editOpen}
        onClose={() => setEditOpen(false)}
        user={profileUser}
        onSaved={(u) => {
          setData((prev) => (prev ? { ...prev, user: u } : prev));
          setUser(u);
        }}
      />
      <PasswordModal open={pwdOpen} onClose={() => setPwdOpen(false)} />
      {profileUser.role === 'admin' && <MembersModal open={membersOpen} onClose={() => setMembersOpen(false)} currentUser={profileUser} />}

      <CategoryNameModal
        open={createOpen}
        mode="create"
        initialName=""
        onClose={() => setCreateOpen(false)}
        onSubmit={submitCreate}
      />
      <CategoryNameModal
        open={!!renameTarget}
        mode="rename"
        initialName={renameTarget?.name ?? ''}
        onClose={() => setRenameTarget(null)}
        onSubmit={submitRename}
      />
      <DeleteCategoryModal
        target={deleteTarget}
        defaultName={defaultName}
        onClose={() => setDeleteTarget(null)}
        onConfirm={confirmDelete}
      />
      <CategoryPicker
        open={!!pickerTarget}
        onClose={() => setPickerTarget(null)}
        kind={pickerTarget?.kind ?? 'album'}
        refId={pickerTarget?.id ?? null}
        refTitle={pickerTarget?.title}
        currentCategoryId={pickerTarget?.categoryId ?? null}
      />
    </div>
  );
}
