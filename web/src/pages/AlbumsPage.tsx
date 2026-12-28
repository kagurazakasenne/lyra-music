import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Disc3, LoaderCircle } from 'lucide-react';
import { api } from '../api';
import type { Album, Track } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import { PlayActions } from '../components/PlayActions';
import { AlbumCard } from '../components/Cards';
import { EmptyState } from '../components/EmptyState';

const SORTS = [
  { value: 'recent', label: '最近加入', trackSort: 'added' },
  { value: 'title', label: '按专辑名', trackSort: 'album' },
  { value: 'artist', label: '按歌手', trackSort: 'artist' },
  { value: 'year', label: '按年份', trackSort: 'album' },
];

export function AlbumsPage() {
  const player = usePlayer();
  const { error: toastError } = useToast();
  const [albums, setAlbums] = useState<Album[]>([]);
  const [total, setTotal] = useState(0);
  const [sort, setSort] = useState('recent');
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState<string | null>(null);
  const [fatal, setFatal] = useState<string | null>(null);

  const load = useCallback(async (nextSort: string) => {
    setLoading(true);
    try {
      const res = await api<{ albums: Album[]; total: number }>(`/albums?limit=500&sort=${encodeURIComponent(nextSort)}`);
      setAlbums(res.albums);
      setTotal(res.total);
      setFatal(null);
    } catch (e) {
      setFatal(e instanceof Error ? e.message : '加载专辑失败');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load(sort);
  }, [sort, load]);

  const playAll = async (shuffle: boolean) => {
    if (busy) return;
    setBusy(shuffle ? 'shuffle' : 'order');
    try {
      const trackSort = SORTS.find((s) => s.value === sort)?.trackSort || 'album';
      const res = await api<{ tracks: Track[] }>(`/tracks?all=1&sort=${trackSort}`);
      if (!res.tracks.length) {
        toastError('还没有可播放的歌曲');
        return;
      }
      player.playCollection(res.tracks, 0, { shuffle, label: '全部专辑' });
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法加载专辑歌曲');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="page albums-page">
      <header className="page-head">
        <div>
          <div className="eyebrow">音乐库</div>
          <h1 className="page-title">专辑</h1>
          <p className="page-subtitle">{total.toLocaleString('zh-CN')} 张专辑，每一张封面都缓存在固态硬盘上。</p>
        </div>
        <div className="page-head__actions">
          <label className="select-wrap">
            <span className="sr-only">排序方式</span>
            <select className="select" value={sort} onChange={(e) => setSort(e.target.value)} aria-label="排序方式">
              {SORTS.map((s) => <option key={s.value} value={s.value}>{s.label}</option>)}
            </select>
          </label>
          <PlayActions onOrder={() => void playAll(false)} onShuffle={() => void playAll(true)} disabled={total === 0 || busy !== null} />
        </div>
      </header>

      {loading ? (
        <div className="card-grid">{[0, 1, 2, 3, 4, 5, 6, 7, 8, 9].map((i) => <div key={i} className="skeleton skeleton--card" />)}</div>
      ) : fatal ? (
        <EmptyState icon={<Disc3 size={28} />} title="无法加载专辑" description={fatal} action={<button type="button" className="btn btn--primary" onClick={() => void load(sort)}>重试</button>} />
      ) : albums.length === 0 ? (
        <EmptyState
          icon={<Disc3 size={30} />}
          title="还没有专辑"
          description="扫描音乐库后，带有专辑标签的歌曲会自动归入专辑。"
          action={<Link to="/" className="btn btn--primary">去首页扫描</Link>}
        />
      ) : (
        <>
          <div className="card-grid">
            {albums.map((album) => <AlbumCard key={album.id} album={album} />)}
          </div>
          {busy && <div className="floating-busy"><LoaderCircle size={16} className="spin" /> 正在准备播放列表…</div>}
        </>
      )}
    </div>
  );
}
