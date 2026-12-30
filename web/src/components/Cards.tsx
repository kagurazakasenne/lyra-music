import { Link } from 'react-router-dom';
import type { ReactNode } from 'react';
import { Play } from 'lucide-react';
import type { Album, Artist, Folder, Genre, Track } from '../types';
import { api } from '../api';
import { Artwork } from './Artwork';
import { PlayActions } from './PlayActions';
import { useCollectionPlay } from '../hooks/usePlayCollection';
import { formatDuration } from '../lib/format';

export function AlbumCard({ album, actions, badge }: { album: Album; actions?: ReactNode; badge?: ReactNode }) {
  const { play, busy } = useCollectionPlay();
  const key = `album-${album.id}`;
  const load = () => api<{ album: Album; tracks: Track[] }>(`/albums/${album.id}`).then((r) => r.tracks);
  return (
    <article className="media-card">
      {actions && <div className="media-card__actions">{actions}</div>}
      <Link to={`/albums/${album.id}`} className="media-card__link" aria-label={`${album.title}，${album.album_artist}`}>
        <div className="media-card__art">
          <Artwork src={album.cover_url} seed={`${album.title}-${album.album_artist}`} rounded="lg" />
          <PlayActions
            variant="icon"
            className="media-card__overlay"
            disabled={busy === key}
            onOrder={() => void play(key, load, `专辑 · ${album.title}`, false)}
            onShuffle={() => void play(key, load, `专辑 · ${album.title}`, true)}
          />
        </div>
        <div className="media-card__meta">
          <div className="media-card__title">{album.title}</div>
          <div className="media-card__sub">{[album.album_artist, album.year || null].filter(Boolean).join(' · ')}</div>
          {badge && <div className="media-card__badge">{badge}</div>}
        </div>
      </Link>
    </article>
  );
}

export function ArtistCard({ artist }: { artist: Artist }) {
  const { play, busy } = useCollectionPlay();
  const key = `artist-${artist.id}`;
  const load = () => api<{ artist: Artist; albums: Album[]; tracks: Track[] }>(`/artists/${artist.id}`).then((r) => r.tracks);
  return (
    <article className="media-card media-card--artist">
      <Link to={`/artists/${artist.id}`} className="media-card__link" aria-label={artist.name}>
        <div className="media-card__art media-card__art--round">
          <Artwork src={artist.cover_url} seed={artist.name} rounded="circle" />
          <PlayActions
            variant="icon"
            className="media-card__overlay media-card__overlay--round"
            disabled={busy === key}
            onOrder={() => void play(key, load, `歌手 · ${artist.name}`, false)}
            onShuffle={() => void play(key, load, `歌手 · ${artist.name}`, true)}
          />
        </div>
        <div className="media-card__meta media-card__meta--center">
          <div className="media-card__title">{artist.name}</div>
          <div className="media-card__sub">{artist.album_count} 张专辑 · {artist.track_count} 首</div>
        </div>
      </Link>
    </article>
  );
}

export function FolderCard({ folder, actions, badge }: { folder: Folder; actions?: ReactNode; badge?: ReactNode }) {
  const { play, busy } = useCollectionPlay();
  const key = `folder-${folder.id}`;
  const load = () => api<{ tracks: Track[] }>(`/folders/${folder.id}/tracks`).then((r) => r.tracks);
  return (
    <article className="media-card media-card--folder">
      {actions && <div className="media-card__actions">{actions}</div>}
      <Link to={`/folders/${folder.id}`} className="media-card__link" aria-label={`${folder.name} 文件夹`}>
        <div className="media-card__art">
          <Artwork src={folder.cover_url} seed={folder.path || folder.name} rounded="lg" />
          <div className="folder-tab" aria-hidden="true" />
          <PlayActions
            variant="icon"
            className="media-card__overlay"
            disabled={busy === key}
            onOrder={() => void play(key, load, `文件夹 · ${folder.name}`, false)}
            onShuffle={() => void play(key, load, `文件夹 · ${folder.name}`, true)}
          />
        </div>
        <div className="media-card__meta">
          <div className="media-card__title">{folder.name}</div>
          <div className="media-card__sub">
            {folder.total_count} 首{folder.child_count > 0 ? ` · ${folder.child_count} 个子文件夹` : ''}
          </div>
          {badge && <div className="media-card__badge">{badge}</div>}
        </div>
      </Link>
    </article>
  );
}

export function GenreCard({ genre }: { genre: Genre }) {
  const { play, busy } = useCollectionPlay();
  const key = `genre-${genre.id}`;
  const load = () => api<{ genre: Genre; tracks: Track[] }>(`/genres/${genre.id}`).then((r) => r.tracks);
  return (
    <article className="genre-card">
      <Link to={`/genres/${genre.id}`} className="genre-card__link">
        <Artwork src={genre.cover_url} seed={genre.name} rounded="lg" />
        <div className="genre-card__scrim" />
        <div className="genre-card__text">
          <span className="genre-card__name">{genre.name}</span>
          <span className="genre-card__count">{genre.track_count} 首</span>
        </div>
      </Link>
      <PlayActions
        variant="icon"
        className="genre-card__actions"
        disabled={busy === key}
        onOrder={() => void play(key, load, `风格 · ${genre.name}`, false)}
        onShuffle={() => void play(key, load, `风格 · ${genre.name}`, true)}
      />
    </article>
  );
}

export function RecentCard({ track, onPlay, active, playing }: { track: Track; onPlay: () => void; active?: boolean; playing?: boolean }) {
  return (
    <article className={`recent-card ${active ? 'is-active' : ''}`}>
      <button type="button" className="recent-card__btn" onClick={onPlay} aria-label={`播放 ${track.title}`}>
        <div className="recent-card__art">
          <Artwork src={track.cover_url} seed={`${track.album}-${track.artist}`} rounded="lg" />
          <span className="recent-card__play" aria-hidden="true">
            {active && playing ? <span className="eq eq--playing eq--light"><i /><i /><i /></span> : <Play size={18} fill="currentColor" />}
          </span>
        </div>
        <div className="recent-card__meta">
          <span className="recent-card__title">{track.title}</span>
          <span className="recent-card__sub">{track.artist} · {formatDuration(track.duration_ms)}</span>
        </div>
      </button>
    </article>
  );
}
