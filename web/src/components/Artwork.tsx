import { useEffect, useState, type CSSProperties } from 'react';
import { Music2 } from 'lucide-react';
import { hashHue } from '../lib/format';

interface ArtworkProps {
  src?: string | null;
  alt?: string;
  seed?: string;
  className?: string;
  rounded?: 'sm' | 'md' | 'lg' | 'xl' | 'circle' | 'none';
  priority?: boolean;
  size?: 'xs' | 'sm' | 'md' | 'lg' | 'xl' | 'fill';
}

export function Artwork({ src, alt = '', seed = '', className = '', rounded = 'md', priority = false, size = 'fill' }: ArtworkProps) {
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    setFailed(false);
  }, [src]);
  const hue = hashHue(seed || alt || 'lyra');
  const style = {
    '--art-h': hue,
    '--art-h2': (hue + 38) % 360,
  } as CSSProperties;
  const showImage = !!src && !failed;
  return (
    <div
      className={`artwork artwork--${rounded} artwork--${size} ${className}`}
      style={style}
      role="img"
      aria-label={alt || '专辑封面'}
    >
      {showImage ? (
        <img
          src={src}
          alt=""
          loading={priority ? 'eager' : 'lazy'}
          decoding="async"
          draggable={false}
          onError={() => setFailed(true)}
        />
      ) : (
        <div className="artwork__fallback" aria-hidden="true">
          <span className="artwork__disc" />
          <Music2 size={size === 'xs' ? 14 : size === 'sm' ? 18 : 24} strokeWidth={1.6} />
          {size !== 'xs' && size !== 'sm' && <span className="artwork__glow" />}
        </div>
      )}
    </div>
  );
}
