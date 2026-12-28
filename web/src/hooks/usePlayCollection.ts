import { useCallback, useState } from 'react';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import type { Track } from '../types';

type Loader = () => Promise<Track[]>;

export function useCollectionPlay() {
  const player = usePlayer();
  const { error } = useToast();
  const [busy, setBusy] = useState<string | null>(null);

  const play = useCallback(async (key: string, loader: Loader, label: string, shuffle: boolean) => {
    if (busy === key) return;
    setBusy(key);
    try {
      const tracks = await loader();
      if (!tracks.length) {
        error('这里还没有可播放的歌曲');
        return;
      }
      player.playCollection(tracks, 0, { shuffle, label });
    } catch (e) {
      error(e instanceof Error ? e.message : '加载歌曲失败');
    } finally {
      setBusy(null);
    }
  }, [busy, error, player]);

  return { play, busy };
}
