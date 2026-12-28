import { useEffect, useRef } from 'react';
import { createPortal } from 'react-dom';
import { AnimatePresence, motion, useReducedMotion } from 'motion/react';
import { X } from 'lucide-react';
import { Artwork } from './Artwork';

interface CoverLightboxProps {
  open: boolean;
  onClose: () => void;
  src?: string | null;
  seed?: string;
  title: string;
  subtitle?: string;
}

export function CoverLightbox({ open, onClose, src, seed, title, subtitle }: CoverLightboxProps) {
  const reduce = useReducedMotion();
  const closeRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!open) return;
    const previous = document.activeElement as HTMLElement | null;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        onClose();
      }
    };
    document.addEventListener('keydown', onKey, true);
    window.setTimeout(() => closeRef.current?.focus({ preventScroll: true }), 30);
    return () => {
      document.removeEventListener('keydown', onKey, true);
      previous?.focus?.({ preventScroll: true });
    };
  }, [open, onClose]);

  return createPortal(
    <AnimatePresence>
      {open && (
        <motion.div
          className="lightbox"
          role="dialog"
          aria-modal="true"
          aria-label={`${title} 封面`}
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={{ duration: reduce ? 0.12 : 0.24 }}
          onClick={onClose}
        >
          <button ref={closeRef} type="button" className="icon-btn lightbox__close" onClick={onClose} aria-label="关闭封面">
            <X size={22} />
          </button>
          <motion.div
            className="lightbox__inner"
            initial={reduce ? { opacity: 0 } : { opacity: 0, scale: 0.92, y: 14 }}
            animate={reduce ? { opacity: 1 } : { opacity: 1, scale: 1, y: 0 }}
            exit={reduce ? { opacity: 0 } : { opacity: 0, scale: 0.95 }}
            transition={reduce ? { duration: 0.15 } : { type: 'spring', bounce: 0.08, duration: 0.42 }}
            onClick={(e) => e.stopPropagation()}
          >
            <div className="lightbox__art">
              <Artwork src={src} seed={seed || title} rounded="xl" size="fill" priority />
            </div>
            <div className="lightbox__caption">
              <strong>{title}</strong>
              {subtitle && <span>{subtitle}</span>}
            </div>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>,
    document.body,
  );
}
