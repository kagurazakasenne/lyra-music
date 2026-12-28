import { useId } from 'react';

export function LogoMark({ size = 34 }: { size?: number }) {
  const id = useId().replace(/:/g, '');
  return (
    <svg width={size} height={size} viewBox="0 0 64 64" aria-hidden="true" className="logo-mark">
      <defs>
        <linearGradient id={`lg-${id}`} x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" stopColor="#FF9478" />
          <stop offset="0.55" stopColor="#E8552F" />
          <stop offset="1" stopColor="#B9371C" />
        </linearGradient>
      </defs>
      <rect width="64" height="64" rx="15" fill={`url(#lg-${id})`} />
      <rect x="15" y="27" width="5.5" height="14" rx="2.75" fill="#fff" opacity="0.9" />
      <rect x="24" y="17" width="5.5" height="30" rx="2.75" fill="#fff" />
      <rect x="33" y="22" width="5.5" height="22" rx="2.75" fill="#fff" opacity="0.96" />
      <rect x="42" y="29" width="5.5" height="10" rx="2.75" fill="#fff" opacity="0.78" />
    </svg>
  );
}

export function Wordmark({ compact = false }: { compact?: boolean }) {
  return (
    <span className="wordmark">
      <LogoMark size={compact ? 30 : 34} />
      {!compact && (
        <span className="wordmark__text">
          <span className="wordmark__name">Lyra</span>
          <span className="wordmark__sub">家庭音乐库</span>
        </span>
      )}
    </span>
  );
}
