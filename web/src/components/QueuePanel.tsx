import { useEffect, useRef } from 'react';
import { createPortal } from 'react-dom';
import { AnimatePresence, motion, useReducedMotion } from 'motion/react';
import { ListMusic, Play, Trash2, X } from 'lucide-react';
import { usePlayer } from '../context/PlayerContext';
import { Artwork } from './Artwork';
import { EmptyState } from './EmptyState';
import { formatDuration } from '../lib/format';

interface QueuePanelProps {
  open: boolean;
  onClose: () => void;
}

export function QueuePanel({ open, onClose }: QueuePanelProps) {
  const player = usePlayer();
  const reduce = useReducedMotion();
  const activeRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        onClose();
      }
    };
    document.addEventListener('keydown', onKey, true);
    return () => document.removeEventListener('keydown', onKey, true);
  }, [open, onClose]);

  useEffect(() => {
    if (open) {
      window.setTimeout(() => activeRef.current?.scrollIntoView({ block: 'nearest', behavior: reduce ? 'auto' : 'smooth' }), 60);
    }
  }, [open, reduce]);

  return createPortal(
    <AnimatePresence>
      {open && (
        <div className="queue-layer">
          <motion.div
            className="queue-scrim"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.2 }}
            onClick={onClose}
          />
          <motion.aside
            className="queue-panel"
            role="dialog"
            aria-modal="false"
            aria-label="播放队列"
            initial={reduce ? { opacity: 0 } : { opacity: 0, x: 28, scale: 0.98 }}
            animate={reduce ? { opacity: 1 } : { opacity: 1, x: 0, scale: 1 }}
            exit={reduce ? { opacity: 0 } : { opacity: 0, x: 20, scale: 0.985 }}
            transition={reduce ? { duration: 0.15 } : { type: 'spring', bounce: 0, duration: 0.34 }}
          >
            <header className="queue-head">
              <div>
                <div className="queue-title"><ListMusic size={18} /> 播放队列</div>
                <div className="queue-sub">{player.sourceLabel || '播放队列'} · {player.queue.length} 首</div>
              </div>
              <div className="queue-head__actions">
                {player.queue.length > 0 && (
                  <button type="button" className="btn btn--ghost btn--sm" onClick={player.clearQueue}>
                    <Trash2 size={15} /> 清空
                  </button>
                )}
                <button type="button" className="icon-btn icon-btn--sm" onClick={onClose} aria-label="关闭播放队列">
                  <X size={18} />
                </button>
              </div>
            </header>

            <div className="queue-body">
              {player.queue.length === 0 ? (
                <EmptyState
                  compact
                  icon={<ListMusic size={26} />}
                  title="队列是空的"
                  description="从专辑、文件夹或任意列表选择「顺序播放」或「随机播放」。"
                />
              ) : (
                player.queue.map((track, i) => {
                  const active = i === player.index;
                  return (
                    <div
                      key={`${track.id}-${i}`}
                      ref={active ? activeRef : undefined}
                      className={`queue-item ${active ? 'is-active' : ''}`}
                    >
                      <button type="button" className="queue-item__main" onClick={() => player.playAt(i)} aria-label={`播放 ${track.title}`}>
                        <span className="queue-item__index">
                          {active ? (player.isPlaying ? <span className="eq eq--playing"><i /><i /><i /></span> : <Play size={14} fill="currentColor" />) : <span>{i + 1}</span>}
                        </span>
                        <Artwork src={track.cover_url} seed={`${track.album}-${track.artist}`} rounded="sm" size="xs" />
                        <span className="queue-item__text">
                          <span className="queue-item__title">{track.title}</span>
                          <span className="queue-item__sub">{track.artist}</span>
                        </span>
                        <span className="queue-item__dur tabular">{formatDuration(track.duration_ms)}</span>
                      </button>
                      <button
                        type="button"
                        className="icon-btn icon-btn--sm queue-item__remove"
                        onClick={() => player.removeFromQueue(i)}
                        aria-label={`从队列移除 ${track.title}`}
                        title="从队列移除"
                      >
                        <X size={15} />
                      </button>
                    </div>
                  );
                })
              )}
            </div>
            {player.queue.length > 0 && (
              <footer className="queue-foot">
                随机与循环模式可在底部播放器切换
              </footer>
            )}
          </motion.aside>
        </div>
      )}
    </AnimatePresence>,
    document.body,
  );
}
