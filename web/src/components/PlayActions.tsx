import { Play, Shuffle } from 'lucide-react';

interface PlayActionsProps {
  onOrder: () => void;
  onShuffle: () => void;
  variant?: 'labeled' | 'icon';
  size?: 'sm' | 'md' | 'lg';
  className?: string;
  disabled?: boolean;
}

export function PlayActions({ onOrder, onShuffle, variant = 'labeled', size = 'md', className = '', disabled = false }: PlayActionsProps) {
  if (variant === 'icon') {
    return (
      <div className={`play-actions play-actions--icon ${className}`}>
        <button
          type="button"
          className="overlay-btn overlay-btn--primary"
          aria-label="顺序播放"
          data-tip="顺序播放"
          title="顺序播放"
          disabled={disabled}
          onClick={(e) => { e.stopPropagation(); onOrder(); }}
        >
          <Play size={17} fill="currentColor" />
        </button>
        <button
          type="button"
          className="overlay-btn"
          aria-label="随机播放"
          data-tip="随机播放"
          title="随机播放"
          disabled={disabled}
          onClick={(e) => { e.stopPropagation(); onShuffle(); }}
        >
          <Shuffle size={17} />
        </button>
      </div>
    );
  }
  return (
    <div className={`play-actions play-actions--labeled ${className}`}>
      <button type="button" className={`btn btn--primary ${size === 'lg' ? 'btn--lg' : size === 'sm' ? 'btn--sm' : ''}`} disabled={disabled} onClick={onOrder}>
        <Play size={size === 'lg' ? 19 : 16} fill="currentColor" />
        顺序播放
      </button>
      <button type="button" className={`btn btn--secondary ${size === 'lg' ? 'btn--lg' : size === 'sm' ? 'btn--sm' : ''}`} disabled={disabled} onClick={onShuffle}>
        <Shuffle size={size === 'lg' ? 18 : 15} />
        随机播放
      </button>
    </div>
  );
}
