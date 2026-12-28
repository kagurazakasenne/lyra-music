import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Mic2 } from 'lucide-react';
import { api } from '../api';
import type { ArtistDetail } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { Artwork } from '../components/Artwork';
import { PlayActions } from '../components/PlayActions';
import { AlbumCard } from '../components/Cards';
import { TrackTable } from '../components/TrackTable';
import { SectionHeader } from '../components/SectionHeader';
import { EmptyState } from '../components/EmptyState';

export function ArtistPage() {
  const { id } = useParams();
  const player = usePlayer();
  const [data, setData] = useState<ArtistDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [fatal, setFatal] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setFatal(null);
    try {
      const res = await api<ArtistDetail>(`/artists/${id}`);
      setData(res);
    } catch (e) {
      setData(null);
      setFatal(e instanceof Error ? e.message : '无法读取歌手');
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
        <div className="card-grid">{[0, 1, 2, 3].map((i) => <div key={i} className="skeleton skeleton--card" />)}</div>
      </div>
    );
  }

  if (fatal || !data) {
    return (
      <div className="page">
        <EmptyState
          icon={<Mic2 size={30} />}
          title="找不到这位歌手"
          description={fatal || '它可能已在最近一次扫描中被移除。'}
          action={<Link to="/artists" className="btn btn--primary">返回歌手</Link>}
        />
      </div>
    );
  }

  const { artist, albums, tracks } = data;

  return (
    <div className="page artist-page">
      <section className="detail-hero detail-hero--artist">
        <div className="detail-hero__art detail-hero__art--round">
          <Artwork src={artist.cover_url} seed={artist.name} rounded="circle" size="fill" priority />
        </div>
        <div className="detail-hero__body">
          <div className="eyebrow">歌手</div>
          <h1 className="detail-title">{artist.name}</h1>
          <p className="detail-sub">{artist.album_count} 张专辑 · {artist.track_count} 首歌曲</p>
          <PlayActions
            size="lg"
            onOrder={() => player.playCollection(tracks, 0, { shuffle: false, label: `歌手 · ${artist.name}` })}
            onShuffle={() => player.playCollection(tracks, 0, { shuffle: true, label: `歌手 · ${artist.name}` })}
            disabled={tracks.length === 0}
          />
        </div>
      </section>

      {albums.length > 0 && (
        <section className="detail-section">
          <SectionHeader title="专辑" subtitle={`${albums.length} 张`} />
          <div className="card-grid">
            {albums.map((album) => <AlbumCard key={album.id} album={album} />)}
          </div>
        </section>
      )}

      <section className="detail-section">
        <SectionHeader title="歌曲" subtitle={`${tracks.length} 首`} />
        {tracks.length > 0 ? (
          <TrackTable
            tracks={tracks}
            showAlbum
            onPlay={(i) => player.playCollection(tracks, i, { shuffle: false, label: `歌手 · ${artist.name}` })}
          />
        ) : (
          <EmptyState compact icon={<Mic2 size={26} />} title="这位歌手还没有可播放的歌曲" />
        )}
      </section>
    </div>
  );
}
