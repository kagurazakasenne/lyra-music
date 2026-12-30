import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { api } from '../api';
import { useAuth } from './AuthContext';
import { useToast } from './ToastContext';
import type { Album, FavoriteCategory, FavoriteIDsResponse, FavoriteKind, Folder, Track } from '../types';

/** The built-in category every user has; items with no explicit category live here. */
export const DEFAULT_CATEGORY_ID = 0;
export const DEFAULT_CATEGORY_NAME = '默认收藏夹';

/** An item the user just asked to favorite: the picker asks which category to file it in. */
export interface PendingFavorite {
  kind: FavoriteKind;
  refId: number;
  title: string;
}

interface FavoritesContextValue {
  ids: Set<number>;
  albumIds: Set<number>;
  folderIds: Set<number>;
  categories: FavoriteCategory[];
  version: number;
  pendingFavorite: PendingFavorite | null;
  isFavorite: (id: number) => boolean;
  isAlbumFavorite: (id: number) => boolean;
  isFolderFavorite: (id: number) => boolean;
  /** Hearts / unhearts a track. Hearting opens the category picker; un-hearting is immediate. */
  favoriteTrack: (track: Track) => void;
  favoriteAlbum: (album: Album) => void;
  favoriteFolder: (folder: Folder) => void;
  dismissFavoritePicker: () => void;
  /** Files the pending favorite into a category (null or 0 = default) in a single request. */
  completeFavorite: (categoryId: number | null, labelHint?: string) => Promise<void>;
  toggleFavorite: (track: Track) => Promise<void>;
  toggleAlbumFavorite: (album: Album) => Promise<boolean>;
  toggleFolderFavorite: (folder: Folder) => Promise<boolean>;
  assignCategory: (kind: FavoriteKind, refId: number, categoryId: number | null) => Promise<void>;
  createCategory: (name: string) => Promise<FavoriteCategory>;
  renameCategory: (id: number, name: string) => Promise<void>;
  deleteCategory: (id: number) => Promise<void>;
  reload: () => Promise<void>;
}

const FavoritesContext = createContext<FavoritesContextValue | null>(null);

function favoritePath(kind: FavoriteKind, refId: number): string {
  if (kind === 'album') return `/albums/${refId}/favorite`;
  if (kind === 'folder') return `/folders/${refId}/favorite`;
  return `/tracks/${refId}/favorite`;
}

export function FavoritesProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth();
  const { error, success } = useToast();
  const [ids, setIds] = useState<Set<number>>(new Set());
  const [albumIds, setAlbumIds] = useState<Set<number>>(new Set());
  const [folderIds, setFolderIds] = useState<Set<number>>(new Set());
  const [categories, setCategories] = useState<FavoriteCategory[]>([]);
  const [version, setVersion] = useState(0);
  const [pendingFavorite, setPendingFavorite] = useState<PendingFavorite | null>(null);
  const userIdRef = useRef<number | null>(null);

  const loadCategories = useCallback(async () => {
    const res = await api<{ categories: FavoriteCategory[] }>('/me/favorite-categories');
    setCategories(res.categories || []);
  }, []);

  const loadIds = useCallback(async () => {
    const res = await api<FavoriteIDsResponse>('/me/favorites/ids');
    setIds(new Set(res.ids || []));
    setAlbumIds(new Set(res.album_ids || []));
    setFolderIds(new Set(res.folder_ids || []));
  }, []);

  useEffect(() => {
    let cancelled = false;
    userIdRef.current = user?.id ?? null;
    if (!user) {
      setIds(new Set());
      setAlbumIds(new Set());
      setFolderIds(new Set());
      setCategories([]);
      setPendingFavorite(null);
      return;
    }
    api<FavoriteIDsResponse>('/me/favorites/ids')
      .then((res) => {
        if (cancelled) return;
        setIds(new Set(res.ids || []));
        setAlbumIds(new Set(res.album_ids || []));
        setFolderIds(new Set(res.folder_ids || []));
      })
      .catch(() => {
        /* non-fatal; hearts simply show as empty */
      });
    api<{ categories: FavoriteCategory[] }>('/me/favorite-categories')
      .then((res) => {
        if (!cancelled) setCategories(res.categories || []);
      })
      .catch(() => {
        /* non-fatal */
      });
    return () => {
      cancelled = true;
    };
  }, [user?.id]);

  const isFavorite = useCallback((id: number) => ids.has(id), [ids]);
  const isAlbumFavorite = useCallback((id: number) => albumIds.has(id), [albumIds]);
  const isFolderFavorite = useCallback((id: number) => folderIds.has(id), [folderIds]);

  const toggleFavorite = useCallback(async (track: Track) => {
    const wasFav = ids.has(track.id);
    setIds((prev) => {
      const next = new Set(prev);
      if (wasFav) next.delete(track.id);
      else next.add(track.id);
      return next;
    });
    try {
      if (wasFav) {
        await api<void>(`/tracks/${track.id}/favorite`, { method: 'DELETE' });
      } else {
        await api<void>(`/tracks/${track.id}/favorite`, { method: 'PUT' });
      }
      setVersion((v) => v + 1);
    } catch (e) {
      setIds((prev) => {
        const next = new Set(prev);
        if (wasFav) next.add(track.id);
        else next.delete(track.id);
        return next;
      });
      error(e instanceof Error ? e.message : '收藏操作失败');
    }
  }, [ids, error]);

  const toggleAlbumFavorite = useCallback(async (album: Album) => {
    const wasFav = albumIds.has(album.id);
    setAlbumIds((prev) => {
      const next = new Set(prev);
      if (wasFav) next.delete(album.id);
      else next.add(album.id);
      return next;
    });
    try {
      if (wasFav) {
        await api<void>(`/albums/${album.id}/favorite`, { method: 'DELETE' });
      } else {
        await api<void>(`/albums/${album.id}/favorite`, { method: 'PUT' });
      }
      setVersion((v) => v + 1);
      return true;
    } catch (e) {
      setAlbumIds((prev) => {
        const next = new Set(prev);
        if (wasFav) next.add(album.id);
        else next.delete(album.id);
        return next;
      });
      error(e instanceof Error ? e.message : '收藏专辑失败');
      return false;
    }
  }, [albumIds, error]);

  const toggleFolderFavorite = useCallback(async (folder: Folder) => {
    const wasFav = folderIds.has(folder.id);
    setFolderIds((prev) => {
      const next = new Set(prev);
      if (wasFav) next.delete(folder.id);
      else next.add(folder.id);
      return next;
    });
    try {
      if (wasFav) {
        await api<void>(`/folders/${folder.id}/favorite`, { method: 'DELETE' });
      } else {
        await api<void>(`/folders/${folder.id}/favorite`, { method: 'PUT' });
      }
      setVersion((v) => v + 1);
      return true;
    } catch (e) {
      setFolderIds((prev) => {
        const next = new Set(prev);
        if (wasFav) next.add(folder.id);
        else next.delete(folder.id);
        return next;
      });
      error(e instanceof Error ? e.message : '收藏文件夹失败');
      return false;
    }
  }, [folderIds, error]);

  // Hearting / favoriting something new never files it silently: the picker
  // pops up so the user can choose a category (or accept the default one).
  // Clicking an already-favorited heart still removes it immediately.
  const favoriteTrack = useCallback((track: Track) => {
    if (ids.has(track.id)) {
      void toggleFavorite(track);
      return;
    }
    setPendingFavorite({ kind: 'track', refId: track.id, title: track.title });
  }, [ids, toggleFavorite]);

  const favoriteAlbum = useCallback((album: Album) => {
    if (albumIds.has(album.id)) {
      void toggleAlbumFavorite(album);
      return;
    }
    setPendingFavorite({ kind: 'album', refId: album.id, title: album.title });
  }, [albumIds, toggleAlbumFavorite]);

  const favoriteFolder = useCallback((folder: Folder) => {
    if (folderIds.has(folder.id)) {
      void toggleFolderFavorite(folder);
      return;
    }
    setPendingFavorite({ kind: 'folder', refId: folder.id, title: folder.name });
  }, [folderIds, toggleFolderFavorite]);

  const dismissFavoritePicker = useCallback(() => setPendingFavorite(null), []);

  const completeFavorite = useCallback(async (categoryId: number | null, labelHint?: string) => {
    const p = pendingFavorite;
    if (!p) return;
    const catId = categoryId && categoryId > 0 ? categoryId : null;
    // A category created inside the picker is not in this render's `categories` yet,
    // so the host passes its name explicitly via labelHint.
    const label = catId === null
      ? (categories.find((c) => c.id === DEFAULT_CATEGORY_ID)?.name || DEFAULT_CATEGORY_NAME)
      : (labelHint || categories.find((c) => c.id === catId)?.name || '分类');
    const prefix = p.kind === 'album' ? '已收藏整张专辑到' : p.kind === 'folder' ? '已收藏整个文件夹到' : '已收藏到';
    const add = (prev: Set<number>) => new Set(prev).add(p.refId);
    const remove = (prev: Set<number>) => {
      const next = new Set(prev);
      next.delete(p.refId);
      return next;
    };
    if (p.kind === 'track') setIds(add);
    else if (p.kind === 'album') setAlbumIds(add);
    else setFolderIds(add);
    try {
      await api<void>(favoritePath(p.kind, p.refId), { method: 'PUT', body: { category_id: catId } });
      setPendingFavorite(null);
      setVersion((v) => v + 1);
      success(`${prefix}「${label}」`);
      try {
        await loadCategories();
      } catch {
        /* counts refresh is best-effort */
      }
    } catch (e) {
      if (p.kind === 'track') setIds(remove);
      else if (p.kind === 'album') setAlbumIds(remove);
      else setFolderIds(remove);
      throw e;
    }
  }, [pendingFavorite, categories, loadCategories, success]);

  const assignCategory = useCallback(async (kind: FavoriteKind, refId: number, categoryId: number | null) => {
    await api<void>(`/me/favorites/${kind}/${refId}/category`, { method: 'PUT', body: { category_id: categoryId } });
    setVersion((v) => v + 1);
    try {
      await loadCategories();
    } catch {
      /* counts refresh is best-effort */
    }
  }, [loadCategories]);

  const createCategory = useCallback(async (name: string) => {
    const res = await api<{ category: FavoriteCategory }>('/me/favorite-categories', { method: 'POST', body: { name } });
    try {
      await loadCategories();
    } catch {
      /* best-effort */
    }
    return res.category;
  }, [loadCategories]);

  const renameCategory = useCallback(async (id: number, name: string) => {
    await api<{ category: FavoriteCategory }>(`/me/favorite-categories/${id}`, { method: 'PATCH', body: { name } });
    try {
      await loadCategories();
    } catch {
      /* best-effort */
    }
  }, [loadCategories]);

  const deleteCategory = useCallback(async (id: number) => {
    await api<void>(`/me/favorite-categories/${id}`, { method: 'DELETE' });
    setVersion((v) => v + 1);
    try {
      await loadCategories();
    } catch {
      /* best-effort */
    }
  }, [loadCategories]);

  const reload = useCallback(async () => {
    try {
      await Promise.all([loadIds(), loadCategories()]);
    } catch (e) {
      error(e instanceof Error ? e.message : '刷新收藏失败');
    }
  }, [loadIds, loadCategories, error]);

  const value = useMemo<FavoritesContextValue>(() => ({
    ids, albumIds, folderIds, categories, version, pendingFavorite,
    isFavorite, isAlbumFavorite, isFolderFavorite,
    favoriteTrack, favoriteAlbum, favoriteFolder, dismissFavoritePicker, completeFavorite,
    toggleFavorite, toggleAlbumFavorite, toggleFolderFavorite,
    assignCategory, createCategory, renameCategory, deleteCategory, reload,
  }), [
    ids, albumIds, folderIds, categories, version, pendingFavorite,
    isFavorite, isAlbumFavorite, isFolderFavorite,
    favoriteTrack, favoriteAlbum, favoriteFolder, dismissFavoritePicker, completeFavorite,
    toggleFavorite, toggleAlbumFavorite, toggleFolderFavorite,
    assignCategory, createCategory, renameCategory, deleteCategory, reload,
  ]);

  return <FavoritesContext.Provider value={value}>{children}</FavoritesContext.Provider>;
}

export function useFavorites(): FavoritesContextValue {
  const ctx = useContext(FavoritesContext);
  if (!ctx) throw new Error('useFavorites must be used inside FavoritesProvider');
  return ctx;
}
