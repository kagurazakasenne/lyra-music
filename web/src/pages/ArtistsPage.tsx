import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { LoaderCircle, Mic2 } from 'lucide-react';
import { api } from '../api';
import type { Artist, Track } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import { PlayActions } from '../components/PlayActions';
import { ArtistCard } from '../components/Cards';
import { EmptyState } from '../components/EmptyState';

export function ArtistsPage() {
  const player = usePlayer();
  const { error: toastError } = useToast();
  const [artists, setArtists] = useState<Artist[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState<string | null>(null);
  const [fatal, setFatal] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const res = await api<{ artists: Artist[]; total: number }>('/artists?limit=500');
      setArtists(res.artists);
      setTotal(res.total);
      setFatal(null);
    } catch (e) {
      setFatal(e instanceof Error ? e.message : '加载歌手失败');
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
      const res = await api<{ tracks: Track[] }>('/tracks?all=1&sort=artist');
      if (!res.tracks.length) {
        toastError('还没有可播放的歌曲');
        return;
      }
      player.playCollection(res.tracks, 0, { shuffle, label: '全部歌手' });
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法加载歌曲');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="page artists-page">
      <header className="page-head">
        <div>
          <div className="eyebrow">音乐库</div>
          <h1 className="page-title">歌手</h1>
          <p className="page-subtitle">{total.toLocaleString('zh-CN')} 位歌手与组合，按名字排列。</p>
        </div>
        <div className="page-head__actions">
          <PlayActions onOrder={() => void playAll(false)} onShuffle={() => void playAll(true)} disabled={total === 0 || busy !== null} />
        </div>
      </header>

      {loading ? (
        <div className="card-grid card-grid--artists">{[0, 1, 2, 3, 4, 5, 6, 7].map((i) => <div key={i} className="skeleton skeleton--artist" />)}</div>
      ) : fatal ? (
        <EmptyState icon={<Mic2 size={28} />} title="无法加载歌手" description={fatal} action={<button type="button" className="btn btn--primary" onClick={() => void load()}>重试</button>} />
      ) : artists.length === 0 ? (
        <EmptyState icon={<Mic2 size={30} />} title="还没有歌手" description="扫描音乐库后，歌曲的歌手标签会出现在这里。" action={<Link to="/" className="btn btn--primary">去首页扫描</Link>} />
      ) : (
        <>
          <div className="card-grid card-grid--artists">
            {artists.map((artist) => <ArtistCard key={artist.id} artist={artist} />)}
          </div>
          {busy && <div className="floating-busy"><LoaderCircle size={16} className="spin" /> 正在准备播放列表…</div>}
        </>
      )}
    </div>
  );
}
