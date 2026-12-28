import {
  createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode,
} from 'react';
import { api } from '../api';
import { useToast } from './ToastContext';
import type { RepeatMode, Track } from '../types';
import { clamp } from '../lib/format';

interface PlayerState {
  queue: Track[];
  baseQueue: Track[];
  index: number;
  shuffle: boolean;
  repeat: RepeatMode;
  playIntent: boolean;
  loadToken: number;
  sourceLabel: string;
}

interface PlayOptions {
  shuffle?: boolean;
  label?: string;
}

interface PlayerContextValue {
  queue: Track[];
  index: number;
  shuffle: boolean;
  repeat: RepeatMode;
  sourceLabel: string;
  current: Track | null;
  isPlaying: boolean;
  isLoading: boolean;
  currentTime: number;
  duration: number;
  volume: number;
  muted: boolean;
  error: string | null;
  playCollection: (tracks: Track[], startIndex?: number, options?: PlayOptions) => void;
  playAt: (index: number) => void;
  togglePlay: () => void;
  next: () => void;
  prev: () => void;
  seek: (time: number) => void;
  setVolume: (volume: number) => void;
  toggleMute: () => void;
  toggleShuffle: () => void;
  cycleRepeat: () => void;
  addToQueue: (track: Track) => void;
  playNext: (track: Track) => void;
  removeFromQueue: (index: number) => void;
  clearQueue: () => void;
}

const PlayerContext = createContext<PlayerContextValue | null>(null);

function shuffled<T>(input: T[]): T[] {
  const a = [...input];
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [a[i], a[j]] = [a[j], a[i]];
  }
  return a;
}

function initialVolume(): number {
  try {
    const raw = localStorage.getItem('lyra.volume');
    const v = raw === null ? 0.82 : Number(raw);
    return Number.isFinite(v) ? clamp(v, 0, 1) : 0.82;
  } catch {
    return 0.82;
  }
}

const initialState: PlayerState = {
  queue: [], baseQueue: [], index: 0, shuffle: false, repeat: 'off', playIntent: false, loadToken: 0, sourceLabel: '',
};

export function PlayerProvider({ children }: { children: ReactNode }) {
  const { error: toastError } = useToast();
  const audioRef = useRef<HTMLAudioElement | null>(null);
  const [state, setState] = useState<PlayerState>(initialState);
  const stateRef = useRef(state);
  stateRef.current = state;
  const [isPlaying, setIsPlaying] = useState(false);
  const [isLoading, setIsLoading] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);
  const [duration, setDuration] = useState(0);
  const [volume, setVolumeState] = useState(initialVolume);
  const [muted, setMuted] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const recordedRef = useRef(-1);

  const current = state.queue[state.index] ?? null;

  useEffect(() => {
    const audio = audioRef.current;
    if (audio) {
      audio.volume = volume;
      audio.muted = muted;
    }
  }, [volume, muted]);

  // Load a new source whenever loadToken advances. Reordering the queue (shuffle)
  // or editing upcoming tracks does not advance loadToken, so audio never restarts.
  useEffect(() => {
    const s = stateRef.current;
    const track = s.queue[s.index];
    const audio = audioRef.current;
    if (!audio || !track) return;
    setError(null);
    setIsLoading(s.playIntent);
    setCurrentTime(0);
    setDuration(track.duration_ms > 0 ? track.duration_ms / 1000 : 0);
    recordedRef.current = -1;
    audio.src = `/api/tracks/${track.id}/stream`;
    audio.load();
    if (s.playIntent) {
      const p = audio.play();
      if (p) {
        p.catch((err: DOMException) => {
          if (err?.name === 'AbortError') return;
          setIsLoading(false);
          setIsPlaying(false);
          setError('无法播放此歌曲，请检查文件是否仍然存在');
          setState((prev) => ({ ...prev, playIntent: false }));
        });
      }
    }
  }, [state.loadToken]);

  const handleEnded = useCallback(() => {
    const s = stateRef.current;
    const audio = audioRef.current;
    if (!audio) return;
    if (s.repeat === 'one') {
      audio.currentTime = 0;
      void audio.play().catch(() => undefined);
      return;
    }
    if (s.index < s.queue.length - 1) {
      setState((prev) => ({ ...prev, index: prev.index + 1, loadToken: prev.loadToken + 1, playIntent: true }));
    } else if (s.repeat === 'all' && s.queue.length > 0) {
      setState((prev) => ({ ...prev, index: 0, loadToken: prev.loadToken + 1, playIntent: true }));
    } else {
      setIsPlaying(false);
      setIsLoading(false);
      setState((prev) => ({ ...prev, playIntent: false }));
    }
  }, []);

  const handlePlaying = useCallback(() => {
    setIsPlaying(true);
    setIsLoading(false);
    const s = stateRef.current;
    const track = s.queue[s.index];
    if (!track || recordedRef.current === s.loadToken) return;
    recordedRef.current = s.loadToken;
    api<void>('/me/recent', { body: { track_id: track.id } })
      .then(() => window.dispatchEvent(new Event('lyra:recent-updated')))
      .catch(() => undefined);
  }, []);

  const handleError = useCallback(() => {
    const s = stateRef.current;
    const track = s.queue[s.index];
    if (!track) return;
    setIsLoading(false);
    setIsPlaying(false);
    setError('无法播放此歌曲，文件可能已移动或格式不受支持');
    setState((prev) => ({ ...prev, playIntent: false }));
    toastError(`无法播放《${track.title}》`);
  }, [toastError]);

  const playCollection = useCallback((tracks: Track[], startIndex = 0, options: PlayOptions = {}) => {
    if (!tracks.length) return;
    const start = clamp(startIndex, 0, tracks.length - 1);
    const base = [...tracks];
    let queue: Track[];
    let index: number;
    if (options.shuffle) {
      const chosen = base[start];
      const rest = base.filter((_, i) => i !== start);
      queue = [chosen, ...shuffled(rest)];
      index = 0;
    } else {
      queue = base;
      index = start;
    }
    setError(null);
    setState((prev) => ({
      ...prev,
      queue,
      baseQueue: base,
      index,
      shuffle: !!options.shuffle,
      playIntent: true,
      loadToken: prev.loadToken + 1,
      sourceLabel: options.label || prev.sourceLabel || '播放队列',
    }));
  }, []);

  const togglePlay = useCallback(() => {
    const audio = audioRef.current;
    const s = stateRef.current;
    if (!audio || !s.queue[s.index]) return;
    if (audio.paused) {
      setState((prev) => ({ ...prev, playIntent: true }));
      setIsLoading(true);
      const p = audio.play();
      if (p) {
        p.catch((err: DOMException) => {
          if (err?.name === 'AbortError') return;
          setIsLoading(false);
          setError('无法开始播放，请重试');
        });
      }
    } else {
      audio.pause();
      setState((prev) => ({ ...prev, playIntent: false }));
    }
  }, []);

  const next = useCallback(() => {
    const s = stateRef.current;
    if (!s.queue.length) return;
    if (s.index < s.queue.length - 1) {
      setState((prev) => ({ ...prev, index: prev.index + 1, loadToken: prev.loadToken + 1 }));
    } else if (s.repeat === 'all') {
      setState((prev) => ({ ...prev, index: 0, loadToken: prev.loadToken + 1 }));
    }
  }, []);

  const seek = useCallback((time: number) => {
    const audio = audioRef.current;
    if (!audio) return;
    const d = Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : duration;
    const t = clamp(time, 0, d || 0);
    try {
      audio.currentTime = t;
      setCurrentTime(t);
    } catch {
      /* seeking before metadata is ready is ignored */
    }
  }, [duration]);

  const prev = useCallback(() => {
    const audio = audioRef.current;
    const s = stateRef.current;
    if (!audio || !s.queue.length) return;
    if (audio.currentTime > 3) {
      seek(0);
      return;
    }
    if (s.index > 0) {
      setState((p) => ({ ...p, index: p.index - 1, loadToken: p.loadToken + 1 }));
    } else if (s.repeat === 'all' && s.queue.length > 0) {
      setState((p) => ({ ...p, index: p.queue.length - 1, loadToken: p.loadToken + 1 }));
    } else {
      seek(0);
    }
  }, [seek]);

  const playAt = useCallback((index: number) => {
    const s = stateRef.current;
    if (index < 0 || index >= s.queue.length) return;
    if (index === s.index) {
      if (!s.playIntent) togglePlay();
      return;
    }
    setState((p) => ({ ...p, index, loadToken: p.loadToken + 1, playIntent: true }));
  }, [togglePlay]);

  const setVolume = useCallback((v: number) => {
    const nextVol = clamp(v, 0, 1);
    setVolumeState(nextVol);
    if (nextVol > 0) setMuted(false);
    try {
      localStorage.setItem('lyra.volume', String(nextVol));
    } catch {
      /* ignore */
    }
  }, []);

  const toggleMute = useCallback(() => setMuted((m) => !m), []);

  const toggleShuffle = useCallback(() => {
    const s = stateRef.current;
    if (!s.queue.length) {
      setState((p) => ({ ...p, shuffle: !p.shuffle }));
      return;
    }
    const cur = s.queue[s.index];
    if (!s.shuffle) {
      const rest = s.queue.filter((_, i) => i !== s.index);
      setState((p) => ({ ...p, queue: [cur, ...shuffled(rest)], index: 0, shuffle: true }));
    } else {
      let base = [...s.baseQueue];
      let idx = base.findIndex((t) => t.id === cur.id);
      if (idx < 0) {
        base = [...base, cur];
        idx = base.length - 1;
      }
      setState((p) => ({ ...p, queue: base, baseQueue: base, index: idx, shuffle: false }));
    }
  }, []);

  const cycleRepeat = useCallback(() => {
    setState((p) => ({ ...p, repeat: p.repeat === 'off' ? 'all' : p.repeat === 'all' ? 'one' : 'off' }));
  }, []);

  const addToQueue = useCallback((track: Track) => {
    setState((p) => {
      if (!p.queue.length) {
        return { ...p, queue: [track], baseQueue: [track], index: 0, playIntent: true, loadToken: p.loadToken + 1, sourceLabel: p.sourceLabel || '播放队列' };
      }
      return { ...p, queue: [...p.queue, track], baseQueue: [...p.baseQueue, track] };
    });
  }, []);

  const playNext = useCallback((track: Track) => {
    setState((p) => {
      if (!p.queue.length) {
        return { ...p, queue: [track], baseQueue: [track], index: 0, playIntent: true, loadToken: p.loadToken + 1, sourceLabel: p.sourceLabel || '播放队列' };
      }
      const q = [...p.queue];
      q.splice(p.index + 1, 0, track);
      const b = [...p.baseQueue];
      const cur = p.queue[p.index];
      const bi = b.findIndex((t) => t.id === cur.id);
      if (bi >= 0) b.splice(bi + 1, 0, track);
      else b.push(track);
      return { ...p, queue: q, baseQueue: b };
    });
  }, []);

  const removeFromQueue = useCallback((index: number) => {
    const s = stateRef.current;
    if (index < 0 || index >= s.queue.length) return;
    const removed = s.queue[index];
    const base = [...s.baseQueue];
    const bi = base.findIndex((t) => t.id === removed.id);
    if (bi >= 0) base.splice(bi, 1);
    const q = s.queue.filter((_, i) => i !== index);

    if (q.length === 0) {
      const audio = audioRef.current;
      if (audio) {
        audio.pause();
        audio.removeAttribute('src');
        audio.load();
      }
      setIsPlaying(false);
      setIsLoading(false);
      setCurrentTime(0);
      setDuration(0);
      setState((p) => ({ ...p, queue: [], baseQueue: [], index: 0, playIntent: false, loadToken: p.loadToken + 1 }));
      return;
    }
    if (index === s.index) {
      const nextIndex = index < q.length ? index : index - 1;
      setState((p) => ({ ...p, queue: q, baseQueue: base, index: nextIndex, loadToken: p.loadToken + 1 }));
    } else if (index < s.index) {
      setState((p) => ({ ...p, queue: q, baseQueue: base, index: p.index - 1 }));
    } else {
      setState((p) => ({ ...p, queue: q, baseQueue: base }));
    }
  }, []);

  const clearQueue = useCallback(() => {
    const audio = audioRef.current;
    if (audio) {
      audio.pause();
      audio.removeAttribute('src');
      audio.load();
    }
    setIsPlaying(false);
    setIsLoading(false);
    setError(null);
    setCurrentTime(0);
    setDuration(0);
    setState((p) => ({ ...p, queue: [], baseQueue: [], index: 0, playIntent: false, loadToken: p.loadToken + 1, sourceLabel: '', shuffle: false }));
  }, []);

  // Media Session (lock screen / hardware media keys).
  useEffect(() => {
    if (!('mediaSession' in navigator) || !current) return;
    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: current.title,
        artist: current.artist,
        album: current.album,
        artwork: current.cover_url
          ? [{ src: new URL(current.cover_url, window.location.origin).href, sizes: '640x640', type: 'image/jpeg' }]
          : [],
      });
      navigator.mediaSession.playbackState = isPlaying ? 'playing' : 'paused';
      navigator.mediaSession.setActionHandler('play', () => togglePlay());
      navigator.mediaSession.setActionHandler('pause', () => togglePlay());
      navigator.mediaSession.setActionHandler('previoustrack', () => prev());
      navigator.mediaSession.setActionHandler('nexttrack', () => next());
    } catch {
      /* Media Session is a progressive enhancement */
    }
  }, [current, isPlaying, togglePlay, prev, next]);

  useEffect(() => {
    document.title = current ? `${current.title} · ${current.artist} — Lyra` : 'Lyra · 家庭音乐库';
    return () => {
      document.title = 'Lyra · 家庭音乐库';
    };
  }, [current]);

  // Space toggles playback when no text field or dialog is focused.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.code !== 'Space') return;
      const target = e.target as HTMLElement | null;
      if (target) {
        const tag = target.tagName;
        if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || tag === 'BUTTON' || tag === 'A' || target.isContentEditable) return;
      }
      if (document.querySelector('[aria-modal="true"]')) return;
      if (!stateRef.current.queue.length) return;
      e.preventDefault();
      togglePlay();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [togglePlay]);

  const value = useMemo<PlayerContextValue>(() => ({
    queue: state.queue, index: state.index, shuffle: state.shuffle, repeat: state.repeat, sourceLabel: state.sourceLabel,
    current, isPlaying, isLoading, currentTime, duration, volume, muted, error,
    playCollection, playAt, togglePlay, next, prev, seek, setVolume, toggleMute, toggleShuffle, cycleRepeat,
    addToQueue, playNext, removeFromQueue, clearQueue,
  }), [state.queue, state.index, state.shuffle, state.repeat, state.sourceLabel, current, isPlaying, isLoading, currentTime, duration, volume, muted, error,
    playCollection, playAt, togglePlay, next, prev, seek, setVolume, toggleMute, toggleShuffle, cycleRepeat, addToQueue, playNext, removeFromQueue, clearQueue]);

  return (
    <PlayerContext.Provider value={value}>
      {children}
      <audio
        ref={audioRef}
        preload="metadata"
        onPlay={() => setIsPlaying(true)}
        onPlaying={handlePlaying}
        onPause={() => setIsPlaying(false)}
        onWaiting={() => { if (stateRef.current.playIntent) setIsLoading(true); }}
        onCanPlay={() => setIsLoading(false)}
        onLoadedMetadata={(e) => {
          const d = e.currentTarget.duration;
          if (Number.isFinite(d) && d > 0) setDuration(d);
        }}
        onDurationChange={(e) => {
          const d = e.currentTarget.duration;
          if (Number.isFinite(d) && d > 0) setDuration(d);
        }}
        onTimeUpdate={(e) => setCurrentTime(e.currentTarget.currentTime)}
        onEnded={handleEnded}
        onError={handleError}
      />
    </PlayerContext.Provider>
  );
}

export function usePlayer(): PlayerContextValue {
  const ctx = useContext(PlayerContext);
  if (!ctx) throw new Error('usePlayer must be used inside PlayerProvider');
  return ctx;
}
