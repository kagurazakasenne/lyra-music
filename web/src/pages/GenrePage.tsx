import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { AudioLines } from 'lucide-react';
import { api } from '../api';
import type { GenreDetail } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { Artwork } from '../components/Artwork';
import { PlayActions } from '../components/PlayActions';
import { TrackTable } from '../components/TrackTable';
import { SectionHeader } from '../components/SectionHeader';
import { EmptyState } from '../components/EmptyState';

export function GenrePage() {
  const { id } = useParams();
  const player = usePlayer();
  const [data, setData] = useState<GenreDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [fatal, setFatal] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setFatal(null);
    try {
      const res = await api<GenreDetail>(`/genres/${id}`);
      setData(res);
    } catch (e) {
      setData(null);
      setFatal(e instanceof Error ? e.message : '无法读取风格');
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    void load();
  }, [load]);

  if (loading) {
    return (
      <div className="page">
        <div className="skeleton skeleton--hero" />
        <div className="list-skeleton">{[0, 1, 2, 3, 4, 5].map((i) => <div key={i} className="skeleton skeleton--row" />)}</div>
      </div>
    );
  }

  if (fatal || !data) {
    return (
      <div className="page">
        <EmptyState
          icon={<AudioLines size={30} />}
          title="找不到这个风格"
          description={fatal || '它可能已在最近一次扫描中被移除。'}
          action={<Link to="/genres" className="btn btn--primary">返回风格</Link>}
        />
      </div>
    );
  }

  const { genre, tracks } = data;

  return (
    <div className="page genre-page">
      <section className="detail-hero detail-hero--genre">
        <div className="detail-hero__art detail-hero__art--genre">
          <Artwork src={genre.cover_url} seed={genre.name} rounded="xl" size="fill" priority />
          <div className="detail-hero__genre-scrim" />
          <span className="detail-hero__genre-name">{genre.name}</span>
        </div>
        <div className="detail-hero__body">
          <div className="eyebrow">风格</div>
          <h1 className="detail-title">{genre.name}</h1>
          <p className="detail-sub">{genre.track_count} 首歌曲</p>
          <PlayActions
            size="lg"
            onOrder={() => player.playCollection(tracks, 0, { shuffle: false, label: `风格 · ${genre.name}` })}
            onShuffle={() => player.playCollection(tracks, 0, { shuffle: true, label: `风格 · ${genre.name}` })}
            disabled={tracks.length === 0}
          />
        </div>
      </section>

      <section className="detail-section">
        <SectionHeader title="歌曲" subtitle={`${tracks.length} 首`} />
        {tracks.length > 0 ? (
          <TrackTable
            tracks={tracks}
            showAlbum
            onPlay={(i) => player.playCollection(tracks, i, { shuffle: false, label: `风格 · ${genre.name}` })}
          />
        ) : (
          <EmptyState compact icon={<AudioLines size={26} />} title="这个风格下还没有歌曲" />
        )}
      </section>
    </div>
  );
}
