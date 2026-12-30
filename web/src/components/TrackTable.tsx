import { useState } from 'react';
import {
  AudioLines, FolderOpen, Heart, Info, ListPlus, MoreHorizontal, Play, PlaySquare,
} from 'lucide-react';
import type { Track } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { useFavorites } from '../context/FavoritesContext';
import { useToast } from '../context/ToastContext';
import { Artwork } from './Artwork';
import { CategoryPicker } from './CategoryPicker';
import { Menu } from './Menu';
import { Modal } from './Modal';
import { TrackInfo } from './TrackInfo';
import { useTrackDetail } from '../hooks/useTrackDetail';
import { formatDuration } from '../lib/format';

interface TrackTableProps {
  tracks: Track[];
  onPlay: (index: number) => void;
  showAlbum?: boolean;
  onInfo?: (track: Track) => void;
  compact?: boolean;
  className?: string;
}

function InfoDialog({ track, onClose }: { track: Track | null; onClose: () => void }) {
  const { detail, loading, error } = useTrackDetail(track?.id);
  return (
    <Modal open={!!track} onClose={onClose} title="歌曲信息" size="lg">
      {track && <TrackInfo track={track} detail={detail} loading={loading} error={error} />}
    </Modal>
  );
}

export function TrackTable({ tracks, onPlay, showAlbum = true, onInfo, compact = false, className = '' }: TrackTableProps) {
  const player = usePlayer();
  const { isFavorite, favoriteTrack } = useFavorites();
  const { success } = useToast();
  const [infoTrack, setInfoTrack] = useState<Track | null>(null);
  const [catTrack, setCatTrack] = useState<Track | null>(null);

  const openInfo = (track: Track) => {
    if (onInfo) onInfo(track);
    else setInfoTrack(track);
  };

  return (
    <>
      <div className={`track-table ${showAlbum ? '' : 'track-table--no-album'} ${compact ? 'track-table--compact' : ''} ${className}`} role="table" aria-label="歌曲列表">
        <div className="track-row track-row--head" role="row">
          <div className="track-cell track-cell--index" role="columnheader">#</div>
          <div className="track-cell track-cell--title" role="columnheader">歌曲</div>
          {showAlbum && <div className="track-cell track-cell--album" role="columnheader">专辑</div>}
          <div className="track-cell track-cell--duration" role="columnheader">时长</div>
          <div className="track-cell track-cell--fav" role="columnheader"><span className="sr-only">收藏</span></div>
          <div className="track-cell track-cell--more" role="columnheader"><span className="sr-only">更多</span></div>
        </div>
        {tracks.map((track, index) => {
          const active = player.current?.id === track.id;
          const fav = isFavorite(track.id);
          return (
            <div
              key={`${track.id}-${index}`}
              className={`track-row ${active ? 'is-active' : ''}`}
              role="row"
              onDoubleClick={() => onPlay(index)}
            >
              <div className="track-cell track-cell--index" role="cell">
                <button
                  type="button"
                  className="track-index"
                  onClick={() => onPlay(index)}
                  aria-label={`播放 ${track.title}`}
                  title={active ? (player.isPlaying ? '正在播放' : '继续播放') : '播放'}
                >
                  {active ? (
                    <span className={`eq ${player.isPlaying ? 'eq--playing' : ''}`} aria-hidden="true"><i /><i /><i /></span>
                  ) : (
                    <>
                      <span className="track-index__num">{index + 1}</span>
                      <Play className="track-index__play" size={14} fill="currentColor" aria-hidden="true" />
                    </>
                  )}
                </button>
              </div>
              <div className="track-cell track-cell--title" role="cell">
                <button type="button" className="track-title-btn" onClick={() => onPlay(index)}>
                  <Artwork src={track.cover_url} seed={`${track.album}-${track.artist}`} size="sm" rounded="sm" />
                  <span className="track-title-text">
                    <span className="track-title">{track.title}</span>
                    <span className="track-sub">{track.artist}</span>
                  </span>
                </button>
              </div>
              {showAlbum && (
                <div className="track-cell track-cell--album" role="cell">
                  <span className="track-album" title={track.album}>{track.album}</span>
                </div>
              )}
              <div className="track-cell track-cell--duration" role="cell">
                <span className="tabular">{formatDuration(track.duration_ms)}</span>
                {track.needs_transcode && <span className="mini-badge" title="首次播放时自动转码">转码</span>}
              </div>
              <div className="track-cell track-cell--fav" role="cell">
                <button
                  type="button"
                  className={`icon-btn icon-btn--sm heart-btn ${fav ? 'is-fav' : ''}`}
                  onClick={() => favoriteTrack(track)}
                  aria-label={fav ? `取消收藏 ${track.title}` : `收藏 ${track.title}`}
                  aria-pressed={fav}
                  title={fav ? '取消收藏' : '收藏'}
                >
                  <Heart size={17} fill={fav ? 'currentColor' : 'none'} />
                </button>
              </div>
              <div className="track-cell track-cell--more" role="cell">
                <Menu
                  label={`${track.title} 的更多操作`}
                  button={<MoreHorizontal size={18} />}
                  items={[
                    { label: '下一首播放', icon: <PlaySquare size={16} />, onClick: () => { player.playNext(track); success('已设为下一首播放'); } },
                    { label: '添加到队列', icon: <ListPlus size={16} />, onClick: () => { player.addToQueue(track); success('已添加到播放队列'); } },
                    {
                      label: fav ? '取消收藏' : '收藏',
                      icon: <Heart size={16} fill={fav ? 'currentColor' : 'none'} />,
                      onClick: () => favoriteTrack(track),
                    },
                    ...(fav ? [{ label: '移动到分类…', icon: <FolderOpen size={16} />, onClick: () => setCatTrack(track) }] : []),
                    { label: '歌曲信息', icon: <Info size={16} />, onClick: () => openInfo(track), separatorBefore: true },
                  ]}
                />
              </div>
            </div>
          );
        })}
      </div>
      {!onInfo && <InfoDialog track={infoTrack} onClose={() => setInfoTrack(null)} />}
      <CategoryPicker
        open={!!catTrack}
        onClose={() => setCatTrack(null)}
        kind="track"
        refId={catTrack?.id ?? null}
        refTitle={catTrack?.title}
        currentCategoryId={catTrack?.category_id ?? null}
      />
    </>
  );
}
