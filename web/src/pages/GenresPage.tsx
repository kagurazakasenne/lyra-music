import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { AudioLines, LoaderCircle } from 'lucide-react';
import { api } from '../api';
import type { Genre, Track } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import { PlayActions } from '../components/PlayActions';
import { GenreCard } from '../components/Cards';
import { EmptyState } from '../components/EmptyState';

export function GenresPage() {
  const player = usePlayer();
  const { error: toastError } = useToast();
  const [genres, setGenres] = useState<Genre[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState<string | null>(null);
  const [fatal, setFatal] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const res = await api<{ genres: Genre[] }>('/genres');
      setGenres(res.genres);
      setFatal(null);
    } catch (e) {
      setFatal(e instanceof Error ? e.message : '加载风格失败');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const playAll = async (shuffle: boolean) => {
    if (busy) return;
    setBusy(shuffle ? 'shuffle' : 'order');
    try {
      const res = await api<{ tracks: Track[] }>('/tracks?all=1&sort=title');
      if (!res.tracks.length) {
        toastError('还没有可播放的歌曲');
        return;
      }
      player.playCollection(res.tracks, 0, { shuffle, label: '全部风格' });
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法加载歌曲');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="page genres-page">
      <header className="page-head">
        <div>
          <div className="eyebrow">音乐库</div>
          <h1 className="page-title">风格</h1>
          <p className="page-subtitle">{genres.length} 种风格，按歌曲数量从多到少排列。</p>
        </div>
        <div className="page-head__actions">
          <PlayActions onOrder={() => void playAll(false)} onShuffle={() => void playAll(true)} disabled={genres.length === 0 || busy !== null} />
        </div>
      </header>

      {loading ? (
        <div className="genre-grid">{[0, 1, 2, 3, 4, 5].map((i) => <div key={i} className="skeleton skeleton--genre" />)}</div>
      ) : fatal ? (
        <EmptyState icon={<AudioLines size={28} />} title="无法加载风格" description={fatal} action={<button type="button" className="btn btn--primary" onClick={() => void load()}>重试</button>} />
      ) : genres.length === 0 ? (
        <EmptyState icon={<AudioLines size={30} />} title="还没有风格" description="扫描音乐库后，歌曲的风格标签会出现在这里。" action={<Link to="/" className="btn btn--primary">去首页扫描</Link>} />
      ) : (
        <>
          <div className="genre-grid">
            {genres.map((genre) => <GenreCard key={genre.id} genre={genre} />)}
          </div>
          {busy && <div className="floating-busy"><LoaderCircle size={16} className="spin" /> 正在准备播放列表…</div>}
        </>
      )}
    </div>
  );
}
