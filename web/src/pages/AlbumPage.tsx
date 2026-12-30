import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Disc3, Heart, Maximize2 } from 'lucide-react';
import { api } from '../api';
import type { AlbumDetail } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { useFavorites } from '../context/FavoritesContext';
import { useToast } from '../context/ToastContext';
import { Artwork } from '../components/Artwork';
import { PlayActions } from '../components/PlayActions';
import { TrackTable } from '../components/TrackTable';
import { CoverLightbox } from '../components/CoverLightbox';
import { SectionHeader } from '../components/SectionHeader';
import { EmptyState } from '../components/EmptyState';
import { formatTotalDuration } from '../lib/format';

export function AlbumPage() {
  const { id } = useParams();
  const player = usePlayer();
  const { isAlbumFavorite, favoriteAlbum, toggleAlbumFavorite } = useFavorites();
  const { success } = useToast();
  const [data, setData] = useState<AlbumDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [fatal, setFatal] = useState<string | null>(null);
  const [coverOpen, setCoverOpen] = useState(false);
  const [favBusy, setFavBusy] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setFatal(null);
    try {
      const res = await api<AlbumDetail>(`/albums/${id}`);
      setData(res);
    } catch (e) {
      setData(null);
      setFatal(e instanceof Error ? e.message : '无法读取专辑');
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
          icon={<Disc3 size={30} />}
          title="找不到这张专辑"
          description={fatal || '它可能已在最近一次扫描中被移除。'}
          action={<Link to="/albums" className="btn btn--primary">返回专辑</Link>}
        />
      </div>
    );
  }

  const { album, tracks } = data;
  const fav = isAlbumFavorite(album.id);

  const toggleFav = async () => {
    if (favBusy) return;
    if (!fav) {
      // Hearting opens the category picker; the toast comes from the picker once filed.
      favoriteAlbum(album);
      return;
    }
    setFavBusy(true);
    try {
      const ok = await toggleAlbumFavorite(album);
      if (ok) success('已取消收藏专辑');
    } finally {
      setFavBusy(false);
    }
  };

  return (
    <div className="page album-page">
      <section className="detail-hero detail-hero--album">
        <button type="button" className="detail-hero__art detail-hero__art--button" onClick={() => setCoverOpen(true)} aria-label="查看大图专辑封面">
          <Artwork src={album.cover_url} seed={`${album.title}-${album.album_artist}`} rounded="xl" size="fill" priority />
          <span className="detail-hero__zoom"><Maximize2 size={15} /> 查看封面</span>
        </button>
        <div className="detail-hero__body">
          <div className="eyebrow">专辑</div>
          <h1 className="detail-title">{album.title}</h1>
          <p className="detail-sub detail-sub--artist">
            {album.artist_id ? <Link to={`/artists/${album.artist_id}`} className="artist-link">{album.album_artist}</Link> : album.album_artist}
          </p>
          <p className="detail-meta">
            {[album.year || null, album.genre || null, `${album.track_count} 首`, formatTotalDuration(album.duration_ms)].filter(Boolean).join(' · ')}
          </p>
          <div className="detail-actions">
            <PlayActions
              size="lg"
              onOrder={() => player.playCollection(tracks, 0, { shuffle: false, label: `专辑 · ${album.title}` })}
              onShuffle={() => player.playCollection(tracks, 0, { shuffle: true, label: `专辑 · ${album.title}` })}
              disabled={tracks.length === 0}
            />
            <button
              type="button"
              className={`btn btn--secondary btn--lg fav-toggle ${fav ? 'is-active' : ''}`}
              aria-pressed={fav}
              disabled={favBusy}
              onClick={() => void toggleFav()}
              title={fav ? '取消收藏整张专辑' : '收藏整张专辑'}
            >
              <Heart size={18} fill={fav ? 'currentColor' : 'none'} />
              {fav ? '已收藏专辑' : '收藏整张专辑'}
            </button>
          </div>
        </div>
      </section>

      <section className="detail-section">
        <SectionHeader title="曲目" subtitle={`${tracks.length} 首`} />
        {tracks.length > 0 ? (
          <TrackTable
            tracks={tracks}
            showAlbum={false}
            onPlay={(i) => player.playCollection(tracks, i, { shuffle: false, label: `专辑 · ${album.title}` })}
          />
        ) : (
          <EmptyState compact icon={<Disc3 size={26} />} title="这张专辑里没有可播放的歌曲" />
        )}
      </section>

      <CoverLightbox
        open={coverOpen}
        onClose={() => setCoverOpen(false)}
        src={album.cover_url}
        seed={`${album.title}-${album.album_artist}`}
        title={album.title}
        subtitle={[album.album_artist, album.year || null].filter(Boolean).join(' · ')}
      />
    </div>
  );
}
