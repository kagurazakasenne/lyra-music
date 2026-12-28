import { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { AnimatePresence, motion, useReducedMotion } from 'motion/react';
import {
  ChevronDown, Heart, Info, LoaderCircle, MicVocal, Pause, Play, Repeat, Repeat1, Shuffle,
  SkipBack, SkipForward, Volume2, VolumeX,
} from 'lucide-react';
import { usePlayer } from '../context/PlayerContext';
import { useFavorites } from '../context/FavoritesContext';
import { useTrackDetail } from '../hooks/useTrackDetail';
import { parseLyrics, activeLyricIndex } from '../lib/lrc';
import { formatTime } from '../lib/format';
import { Artwork } from './Artwork';
import { TrackInfo } from './TrackInfo';
import { CoverLightbox } from './CoverLightbox';
import { EmptyState } from './EmptyState';

export type NowPlayingTab = 'lyrics' | 'info';

interface NowPlayingProps {
  open: boolean;
  tab: NowPlayingTab;
  onTabChange: (tab: NowPlayingTab) => void;
  onClose: () => void;
}

export function NowPlaying({ open, tab, onTabChange, onClose }: NowPlayingProps) {
  const player = usePlayer();
  const { isFavorite, toggleFavorite } = useFavorites();
  const reduce = useReducedMotion();
  const current = player.current;
  const { detail, loading: detailLoading, error: detailError } = useTrackDetail(open ? current?.id : null);
  const [coverOpen, setCoverOpen] = useState(false);
  const lyricBoxRef = useRef<HTMLDivElement>(null);
  const lyricRefs = useRef<(HTMLButtonElement | null)[]>([]);

  const parsed = useMemo(() => parseLyrics(detail?.lyrics || '', !!detail?.lyrics_synced), [detail?.lyrics, detail?.lyrics_synced]);
  const activeIdx = parsed.synced ? activeLyricIndex(parsed.lines, player.currentTime) : -1;
  const dur = player.duration || (current ? current.duration_ms / 1000 : 0);
  const pct = dur > 0 ? Math.min(100, (player.currentTime / dur) * 100) : 0;
  const fav = current ? isFavorite(current.id) : false;

  useEffect(() => {
    if (!open) return;
    const bodyOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !document.querySelector('.lightbox')) {
        e.stopPropagation();
        onClose();
      }
    };
    document.addEventListener('keydown', onKey, true);
    return () => {
      document.body.style.overflow = bodyOverflow;
      document.removeEventListener('keydown', onKey, true);
    };
  }, [open, onClose]);

  useEffect(() => {
    if (!open || tab !== 'lyrics') return;
    if (activeIdx >= 0) {
      lyricRefs.current[activeIdx]?.scrollIntoView({ behavior: reduce ? 'auto' : 'smooth', block: 'center' });
    } else if (lyricBoxRef.current) {
      lyricBoxRef.current.scrollTop = 0;
    }
  }, [activeIdx, tab, open, reduce, current?.id]);

  return createPortal(
    <AnimatePresence>
      {open && current && (
        <motion.section
          className="now-playing"
          role="dialog"
          aria-modal="true"
          aria-label="正在播放"
          initial={reduce ? { opacity: 0 } : { y: '100%' }}
          animate={reduce ? { opacity: 1 } : { y: 0 }}
          exit={reduce ? { opacity: 0 } : { y: '100%' }}
          transition={reduce ? { duration: 0.16 } : { type: 'spring', bounce: 0.06, duration: 0.46 }}
        >
          <div className="np-backdrop" aria-hidden="true">
            {current.cover_url && <div className="np-glow" style={{ backgroundImage: `url(${current.cover_url})` }} />}
            <div className="np-veil" />
          </div>

          <header className="np-header">
            <button type="button" className="icon-btn np-collapse" onClick={onClose} aria-label="收起正在播放" title="收起">
              <ChevronDown size={22} />
            </button>
            <div className="np-header__title">
              <span className="np-eyebrow">正在播放</span>
              <span className="np-source">{player.sourceLabel || '播放队列'}</span>
            </div>
            <span className="np-header__spacer" />
          </header>

          <div className="np-layout">
            <div className="np-left">
              <div className="np-art-wrap">
                <button type="button" className="np-art" onClick={() => setCoverOpen(true)} aria-label="查看大图封面">
                  <Artwork src={current.cover_url} seed={`${current.album}-${current.artist}`} rounded="xl" size="fill" priority />
                  <span className="np-art__hint">查看封面</span>
                </button>
              </div>

              <div className="np-meta">
                <div className="np-meta__text">
                  <h1 className="np-title">{current.title}</h1>
                  <p className="np-artist">
                    {current.artist}
                    {current.album && <span className="np-album"> — {current.album}</span>}
                  </p>
                </div>
                <button
                  type="button"
                  className={`icon-btn np-heart ${fav ? 'is-fav' : ''}`}
                  onClick={() => void toggleFavorite(current)}
                  aria-label={fav ? '取消收藏' : '收藏'}
                  aria-pressed={fav}
                >
                  <Heart size={21} fill={fav ? 'currentColor' : 'none'} />
                </button>
              </div>

              <div className="np-progress">
                <input
                  type="range"
                  className="slider np-slider"
                  min={0}
                  max={dur || 1}
                  step={0.1}
                  value={Math.min(player.currentTime, dur || 1)}
                  onChange={(e) => player.seek(Number(e.target.value))}
                  style={{ ['--fill' as string]: `${pct}%` }}
                  aria-label="播放进度"
                />
                <div className="np-times">
                  <span className="tabular">{formatTime(player.currentTime)}</span>
                  <span className="tabular">-{formatTime(Math.max(0, dur - player.currentTime))}</span>
                </div>
              </div>

              <div className="np-controls">
                <button type="button" className={`icon-btn np-toggle ${player.shuffle ? 'is-active' : ''}`} onClick={player.toggleShuffle} aria-label="随机播放" aria-pressed={player.shuffle} title="随机播放">
                  <Shuffle size={20} />
                </button>
                <button type="button" className="icon-btn np-skip" onClick={player.prev} aria-label="上一首">
                  <SkipBack size={28} fill="currentColor" />
                </button>
                <button type="button" className="np-play" onClick={player.togglePlay} aria-label={player.isPlaying ? '暂停' : '播放'}>
                  {player.isLoading ? <LoaderCircle size={30} className="spin" /> : player.isPlaying ? <Pause size={30} fill="currentColor" /> : <Play size={30} fill="currentColor" className="play-nudge" />}
                </button>
                <button type="button" className="icon-btn np-skip" onClick={player.next} aria-label="下一首">
                  <SkipForward size={28} fill="currentColor" />
                </button>
                <button
                  type="button"
                  className={`icon-btn np-toggle ${player.repeat !== 'off' ? 'is-active' : ''}`}
                  onClick={player.cycleRepeat}
                  aria-label="循环模式"
                  title={player.repeat === 'off' ? '循环：关闭（顺序播放）' : player.repeat === 'all' ? '列表循环' : '单曲循环'}
                >
                  {player.repeat === 'one' ? <Repeat1 size={21} /> : <Repeat size={20} />}
                </button>
              </div>

              <div className="np-volume">
                <button type="button" className="icon-btn icon-btn--sm" onClick={player.toggleMute} aria-label={player.muted ? '取消静音' : '静音'}>
                  {player.muted || player.volume === 0 ? <VolumeX size={18} /> : <Volume2 size={18} />}
                </button>
                <input
                  type="range"
                  className="slider volume-slider"
                  min={0}
                  max={1}
                  step={0.01}
                  value={player.muted ? 0 : player.volume}
                  onChange={(e) => player.setVolume(Number(e.target.value))}
                  style={{ ['--fill' as string]: `${(player.muted ? 0 : player.volume) * 100}%` }}
                  aria-label="音量"
                />
              </div>
            </div>

            <div className="np-right">
              <div className="np-tabs" role="tablist" aria-label="正在播放面板">
                <button type="button" role="tab" aria-selected={tab === 'lyrics'} className={`np-tab ${tab === 'lyrics' ? 'is-active' : ''}`} onClick={() => onTabChange('lyrics')}>
                  <MicVocal size={16} /> 歌词
                </button>
                <button type="button" role="tab" aria-selected={tab === 'info'} className={`np-tab ${tab === 'info' ? 'is-active' : ''}`} onClick={() => onTabChange('info')}>
                  <Info size={16} /> 歌曲信息
                </button>
              </div>

              <div className="np-panel">
                {tab === 'lyrics' && (
                  <div className={`lyrics-box ${parsed.synced ? 'lyrics-box--synced' : ''}`} ref={lyricBoxRef}>
                    {detailLoading && !detail ? (
                      <div className="lyrics-state">正在读取歌词…</div>
                    ) : parsed.lines.length === 0 ? (
                      <EmptyState
                        compact
                        icon={<MicVocal size={26} />}
                        title="这首歌还没有歌词"
                        description="把同名 .lrc 文件放在歌曲旁边，或把歌词写入音频标签后重新扫描即可显示。"
                      />
                    ) : (
                      <>
                        <div className="lyrics-head">
                          <span>{parsed.synced ? '同步歌词' : '歌词'}</span>
                          <span className="lyrics-source">
                            {detail?.lyrics_source === 'lrc' ? '外挂 LRC' : detail?.lyrics_source === 'embedded' ? '内嵌歌词' : '文本歌词'}
                          </span>
                        </div>
                        {parsed.lines.map((line, i) => (
                          <button
                            key={`${i}-${line.time ?? 'p'}`}
                            ref={(el) => { lyricRefs.current[i] = el; }}
                            type="button"
                            className={`lyric-line ${parsed.synced ? 'lyric-line--synced' : ''} ${i === activeIdx ? 'is-active' : ''} ${activeIdx >= 0 && i < activeIdx ? 'is-past' : ''}`}
                            onClick={() => { if (line.time !== null) player.seek(Math.max(0, line.time)); }}
                            tabIndex={parsed.synced ? 0 : -1}
                            disabled={line.time === null}
                          >
                            {line.text || '♪'}
                          </button>
                        ))}
                        <div className="lyrics-tail" aria-hidden="true" />
                      </>
                    )}
                  </div>
                )}
                {tab === 'info' && (
                  <div className="np-info-scroll">
                    <TrackInfo track={detail || current} detail={detail} loading={detailLoading} error={detailError} compact />
                  </div>
                )}
              </div>
            </div>
          </div>

          <CoverLightbox
            open={coverOpen}
            onClose={() => setCoverOpen(false)}
            src={current.cover_url}
            seed={`${current.album}-${current.artist}`}
            title={current.album || current.title}
            subtitle={current.artist}
          />
        </motion.section>
      )}
    </AnimatePresence>,
    document.body,
  );
}
