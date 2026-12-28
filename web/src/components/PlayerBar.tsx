import {
  ChevronUp, Heart, ListMusic, LoaderCircle, MicVocal, Pause, Play, Repeat, Repeat1, Shuffle,
  SkipBack, SkipForward, Volume1, Volume2, VolumeX,
} from 'lucide-react';
import { usePlayer } from '../context/PlayerContext';
import { useFavorites } from '../context/FavoritesContext';
import { Artwork } from './Artwork';
import { formatTime } from '../lib/format';

interface PlayerBarProps {
  onOpenNowPlaying: (tab?: 'lyrics' | 'info') => void;
  onOpenQueue: () => void;
}

export function PlayerBar({ onOpenNowPlaying, onOpenQueue }: PlayerBarProps) {
  const player = usePlayer();
  const { isFavorite, toggleFavorite } = useFavorites();
  const current = player.current;
  const dur = player.duration || (current ? current.duration_ms / 1000 : 0);
  const pct = dur > 0 ? Math.min(100, (player.currentTime / dur) * 100) : 0;
  const volPct = (player.muted ? 0 : player.volume) * 100;
  const fav = current ? isFavorite(current.id) : false;
  const repeatTitle = player.repeat === 'off' ? '循环：关闭（顺序播放）' : player.repeat === 'all' ? '列表循环' : '单曲循环';

  if (!current) {
    return (
      <footer className="player-bar player-bar--empty" aria-label="播放器">
        <div className="player-empty">
          <span className="player-empty__dot" />
          <span>选择一首歌，或从一个文件夹开始播放</span>
        </div>
      </footer>
    );
  }

  return (
    <footer className="player-bar" aria-label="播放器">
      <div className="player-bar__mobile-progress" aria-hidden="true">
        <span style={{ width: `${pct}%` }} />
      </div>

      <div className="player-bar__left">
        <button type="button" className="player-cover" onClick={() => onOpenNowPlaying()} aria-label="打开正在播放">
          <Artwork src={current.cover_url} seed={`${current.album}-${current.artist}`} rounded="md" priority />
        </button>
        <div className="player-meta">
          <button type="button" className="player-title" onClick={() => onOpenNowPlaying()} title={current.title}>
            {current.title}
          </button>
          <div className={`player-artist ${player.error ? 'is-error' : ''}`} title={player.error || current.artist}>
            {player.error || current.artist}
          </div>
        </div>
        <button
          type="button"
          className={`icon-btn icon-btn--sm heart-btn player-heart ${fav ? 'is-fav' : ''}`}
          onClick={() => void toggleFavorite(current)}
          aria-label={fav ? '取消收藏' : '收藏'}
          aria-pressed={fav}
        >
          <Heart size={17} fill={fav ? 'currentColor' : 'none'} />
        </button>
      </div>

      <div className="player-bar__center">
        <div className="player-controls">
          <button
            type="button"
            className={`icon-btn player-toggle ${player.shuffle ? 'is-active' : ''}`}
            onClick={player.toggleShuffle}
            aria-label="随机播放"
            aria-pressed={player.shuffle}
            title={player.shuffle ? '随机播放：开' : '随机播放：关（顺序播放）'}
          >
            <Shuffle size={17} />
          </button>
          <button type="button" className="icon-btn player-skip" onClick={player.prev} aria-label="上一首" title="上一首">
            <SkipBack size={20} fill="currentColor" />
          </button>
          <button
            type="button"
            className="player-play"
            onClick={player.togglePlay}
            aria-label={player.isPlaying ? '暂停' : '播放'}
            title={player.isPlaying ? '暂停（空格）' : '播放（空格）'}
          >
            {player.isLoading ? <LoaderCircle size={21} className="spin" /> : player.isPlaying ? <Pause size={21} fill="currentColor" /> : <Play size={21} fill="currentColor" className="play-nudge" />}
          </button>
          <button type="button" className="icon-btn player-skip" onClick={player.next} aria-label="下一首" title="下一首">
            <SkipForward size={20} fill="currentColor" />
          </button>
          <button
            type="button"
            className={`icon-btn player-toggle ${player.repeat !== 'off' ? 'is-active' : ''}`}
            onClick={player.cycleRepeat}
            aria-label={repeatTitle}
            title={repeatTitle}
          >
            {player.repeat === 'one' ? <Repeat1 size={18} /> : <Repeat size={17} />}
          </button>
        </div>
        <div className="player-progress">
          <span className="player-time tabular">{formatTime(player.currentTime)}</span>
          <input
            type="range"
            className="slider player-slider"
            min={0}
            max={dur || 1}
            step={0.1}
            value={Math.min(player.currentTime, dur || 1)}
            onChange={(e) => player.seek(Number(e.target.value))}
            style={{ ['--fill' as string]: `${pct}%` }}
            aria-label="播放进度"
            aria-valuetext={`${formatTime(player.currentTime)} / ${formatTime(dur)}`}
          />
          <span className="player-time tabular">{formatTime(dur)}</span>
        </div>
      </div>

      <div className="player-bar__right">
        <button type="button" className="icon-btn icon-btn--sm player-volume-btn" onClick={player.toggleMute} aria-label={player.muted ? '取消静音' : '静音'} title={player.muted ? '取消静音' : '静音'}>
          {player.muted || player.volume === 0 ? <VolumeX size={18} /> : player.volume < 0.5 ? <Volume1 size={18} /> : <Volume2 size={18} />}
        </button>
        <input
          type="range"
          className="slider volume-slider"
          min={0}
          max={1}
          step={0.01}
          value={player.muted ? 0 : player.volume}
          onChange={(e) => player.setVolume(Number(e.target.value))}
          style={{ ['--fill' as string]: `${volPct}%` }}
          aria-label="音量"
        />
        <button type="button" className="icon-btn icon-btn--sm" onClick={() => onOpenNowPlaying('lyrics')} aria-label="歌词" title="歌词">
          <MicVocal size={18} />
        </button>
        <button type="button" className="icon-btn icon-btn--sm queue-btn" onClick={onOpenQueue} aria-label="播放队列" title="播放队列">
          <ListMusic size={18} />
          {player.queue.length > 0 && <span className="queue-count">{player.queue.length > 99 ? '99+' : player.queue.length}</span>}
        </button>
        <button type="button" className="icon-btn icon-btn--sm expand-btn" onClick={() => onOpenNowPlaying()} aria-label="展开正在播放" title="展开正在播放">
          <ChevronUp size={19} />
        </button>
      </div>
    </footer>
  );
}
