import { useCallback, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { AnimatePresence, motion, useReducedMotion } from 'motion/react';

export interface MenuItem {
  label: string;
  icon?: ReactNode;
  onClick: () => void;
  danger?: boolean;
  disabled?: boolean;
  separatorBefore?: boolean;
}

interface MenuProps {
  button: ReactNode;
  label: string;
  items: MenuItem[];
  align?: 'start' | 'end';
  buttonClassName?: string;
  disabled?: boolean;
}

interface Position {
  top?: number;
  bottom?: number;
  left?: number;
  right?: number;
  origin: string;
}

export function Menu({ button, label, items, align = 'end', buttonClassName = 'icon-btn icon-btn--sm', disabled }: MenuProps) {
  const [open, setOpen] = useState(false);
  const [pos, setPos] = useState<Position>({ origin: 'top right' });
  const btnRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const reduce = useReducedMotion();

  const close = useCallback((restore = false) => {
    setOpen(false);
    if (restore) btnRef.current?.focus({ preventScroll: true });
  }, []);

  const place = useCallback(() => {
    const btn = btnRef.current;
    const menu = menuRef.current;
    if (!btn) return;
    const r = btn.getBoundingClientRect();
    const mw = menu?.offsetWidth || 200;
    const mh = menu?.offsetHeight || 220;
    const gap = 8;
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const next: Position = { origin: 'top right' };
    if (align === 'end') {
      next.right = Math.max(8, vw - r.right);
      next.origin = 'top right';
    } else {
      next.left = Math.min(vw - mw - 8, Math.max(8, r.left));
      next.origin = 'top left';
    }
    if (r.bottom + gap + mh > vh - 8 && r.top - gap - mh > 8) {
      next.bottom = vh - r.top + gap;
      next.origin = next.origin.replace('top', 'bottom');
    } else {
      next.top = r.bottom + gap;
    }
    setPos(next);
  }, [align]);

  useLayoutEffect(() => {
    if (!open) return;
    place();
    const raf = requestAnimationFrame(place);
    return () => cancelAnimationFrame(raf);
  }, [open, place]);

  useEffect(() => {
    if (!open) return;
    const onPointer = (e: PointerEvent) => {
      const t = e.target as Node;
      if (btnRef.current?.contains(t) || menuRef.current?.contains(t)) return;
      close();
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        close(true);
        return;
      }
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        const nodes = Array.from(menuRef.current?.querySelectorAll<HTMLButtonElement>('button:not([disabled])') || []);
        if (!nodes.length) return;
        e.preventDefault();
        const idx = nodes.indexOf(document.activeElement as HTMLButtonElement);
        const next = e.key === 'ArrowDown' ? (idx + 1) % nodes.length : (idx - 1 + nodes.length) % nodes.length;
        nodes[next].focus();
      }
    };
    const onScroll = () => close();
    document.addEventListener('pointerdown', onPointer, true);
    document.addEventListener('keydown', onKey, true);
    window.addEventListener('resize', onScroll);
    window.addEventListener('scroll', onScroll, true);
    const t = window.setTimeout(() => {
      menuRef.current?.querySelector<HTMLButtonElement>('button:not([disabled])')?.focus({ preventScroll: true });
    }, 20);
    return () => {
      window.clearTimeout(t);
      document.removeEventListener('pointerdown', onPointer, true);
      document.removeEventListener('keydown', onKey, true);
      window.removeEventListener('resize', onScroll);
      window.removeEventListener('scroll', onScroll, true);
    };
  }, [open, close]);

  return (
    <>
      <button
        ref={btnRef}
        type="button"
        className={buttonClassName}
        aria-label={label}
        aria-haspopup="menu"
        aria-expanded={open}
        disabled={disabled}
        onClick={(e) => {
          e.stopPropagation();
          setOpen((v) => !v);
        }}
      >
        {button}
      </button>
      {createPortal(
        <AnimatePresence>
          {open && (
            <motion.div
              ref={menuRef}
              className="menu"
              role="menu"
              aria-label={label}
              style={{ top: pos.top, bottom: pos.bottom, left: pos.left, right: pos.right, transformOrigin: pos.origin }}
              initial={reduce ? { opacity: 0 } : { opacity: 0, scale: 0.94, y: pos.bottom ? 4 : -4 }}
              animate={reduce ? { opacity: 1 } : { opacity: 1, scale: 1, y: 0 }}
              exit={reduce ? { opacity: 0 } : { opacity: 0, scale: 0.96 }}
              transition={reduce ? { duration: 0.12 } : { type: 'spring', bounce: 0, duration: 0.26 }}
            >
              {items.map((item, i) => (
                <div key={`${item.label}-${i}`}>
                  {item.separatorBefore && <div className="menu__sep" role="separator" />}
                  <button
                    type="button"
                    role="menuitem"
                    className={`menu__item ${item.danger ? 'menu__item--danger' : ''}`}
                    disabled={item.disabled}
                    onClick={(e) => {
                      e.stopPropagation();
                      close(true);
                      item.onClick();
                    }}
                  >
                    {item.icon && <span className="menu__icon">{item.icon}</span>}
                    <span>{item.label}</span>
                  </button>
                </div>
              ))}
            </motion.div>
          )}
        </AnimatePresence>,
        document.body,
      )}
    </>
  );
}
