import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { LoaderCircle, Music2 } from 'lucide-react';
import { api } from '../api';
import type { Track } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import { PlayActions } from '../components/PlayActions';
import { TrackTable } from '../components/TrackTable';
import { EmptyState } from '../components/EmptyState';

const PAGE_SIZE = 100;

const SORTS = [
  { value: 'title', label: '按歌名' },
  { value: 'artist', label: '按歌手' },
  { value: 'album', label: '按专辑' },
  { value: 'added', label: '最近加入' },
  { value: 'duration', label: '按时长' },
];

export function SongsPage() {
  const player = usePlayer();
  const { error: toastError } = useToast();
  const [tracks, setTracks] = useState<Track[]>([]);
  const [total, setTotal] = useState(0);
  const [sort, setSort] = useState('title');
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [fatal, setFatal] = useState<string | null>(null);

  const load = useCallback(async (nextSort: string, offset: number, append: boolean) => {
    if (append) setLoadingMore(true);
    else setLoading(true);
    try {
      const res = await api<{ tracks: Track[]; total: number }>(`/tracks?limit=${PAGE_SIZE}&offset=${offset}&sort=${encodeURIComponent(nextSort)}`);
      setTotal(res.total);
      setTracks((prev) => (append ? [...prev, ...res.tracks] : res.tracks));
      setFatal(null);
    } catch (e) {
      setFatal(e instanceof Error ? e.message : '加载歌曲失败');
    } finally {
      setLoading(false);
      setLoadingMore(false);
    }
  }, []);

  useEffect(() => {
    void load(sort, 0, false);
  }, [sort, load]);

  const playAll = async (shuffle: boolean) => {
    if (busy) return;
    setBusy(shuffle ? 'shuffle' : 'order');
    try {
      const res = await api<{ tracks: Track[] }>(`/tracks?all=1&sort=${encodeURIComponent(sort)}`);
      if (!res.tracks.length) {
        toastError('曲库里还没有歌曲');
        return;
      }
      player.playCollection(res.tracks, 0, { shuffle, label: '歌曲' });
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法加载全部歌曲');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="page songs-page">
      <header className="page-head">
        <div>
          <div className="eyebrow">音乐库</div>
          <h1 className="page-title">歌曲</h1>
          <p className="page-subtitle">曲库中共有 {total.toLocaleString('zh-CN')} 首歌曲，按你的方式排序与播放。</p>
        </div>
        <div className="page-head__actions">
          <label className="select-wrap">
            <span className="sr-only">排序方式</span>
            <select className="select" value={sort} onChange={(e) => setSort(e.target.value)} aria-label="排序方式">
              {SORTS.map((s) => <option key={s.value} value={s.value}>{s.label}</option>)}
            </select>
          </label>
          <PlayActions size="md" onOrder={() => void playAll(false)} onShuffle={() => void playAll(true)} disabled={total === 0 || busy !== null} />
        </div>
      </header>

      {loading ? (
        <div className="list-skeleton">{[0, 1, 2, 3, 4, 5, 6, 7].map((i) => <div key={i} className="skeleton skeleton--row" />)}</div>
      ) : fatal ? (
        <EmptyState icon={<Music2 size={28} />} title="无法加载歌曲" description={fatal} action={<button type="button" className="btn btn--primary" onClick={() => void load(sort, 0, false)}>重试</button>} />
      ) : tracks.length === 0 ? (
        <EmptyState
          icon={<Music2 size={30} />}
          title="曲库里还没有歌曲"
          description="到首页手动扫描音乐库，歌曲就会出现在这里。"
          action={<Link to="/" className="btn btn--primary">去首页扫描</Link>}
        />
      ) : (
        <>
          <TrackTable
            tracks={tracks}
            showAlbum
            onPlay={(i) => player.playCollection(tracks, i, { shuffle: false, label: '歌曲' })}
          />
          {tracks.length < total && (
            <div className="load-more">
              <button type="button" className="btn btn--secondary" onClick={() => void load(sort, tracks.length, true)} disabled={loadingMore}>
                {loadingMore ? <LoaderCircle size={16} className="spin" /> : null}
                {loadingMore ? '正在加载…' : `加载更多（已显示 ${tracks.length} / ${total}）`}
              </button>
            </div>
          )}
        </>
      )}
    </div>
  );
}
