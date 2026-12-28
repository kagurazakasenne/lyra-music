import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api } from '../api';
import { useAuth } from './AuthContext';
import { useToast } from './ToastContext';
import type { Track } from '../types';

interface FavoritesContextValue {
  ids: Set<number>;
  version: number;
  isFavorite: (id: number) => boolean;
  toggleFavorite: (track: Track) => Promise<void>;
}

const FavoritesContext = createContext<FavoritesContextValue | null>(null);

export function FavoritesProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth();
  const { error } = useToast();
  const [ids, setIds] = useState<Set<number>>(new Set());
  const [version, setVersion] = useState(0);

  useEffect(() => {
    let cancelled = false;
    if (!user) {
      setIds(new Set());
      return;
    }
    api<{ ids: number[] }>('/me/favorites/ids')
      .then((res) => {
        if (!cancelled) setIds(new Set(res.ids));
      })
      .catch(() => {
        /* non-fatal; hearts simply show as empty */
      });
    return () => {
      cancelled = true;
    };
  }, [user?.id]);

  const isFavorite = useCallback((id: number) => ids.has(id), [ids]);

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

  const value = useMemo<FavoritesContextValue>(() => ({ ids, version, isFavorite, toggleFavorite }), [ids, version, isFavorite, toggleFavorite]);
  return <FavoritesContext.Provider value={value}>{children}</FavoritesContext.Provider>;
}

export function useFavorites(): FavoritesContextValue {
  const ctx = useContext(FavoritesContext);
  if (!ctx) throw new Error('useFavorites must be used inside FavoritesProvider');
  return ctx;
}
