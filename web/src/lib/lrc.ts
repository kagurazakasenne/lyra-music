export interface LyricLine {
  time: number | null;
  text: string;
}

export interface ParsedLyrics {
  synced: boolean;
  lines: LyricLine[];
  offset: number;
}

const TIME_RE = /\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]/g;
const META_RE = /^\[(ti|ar|al|by|offset|length|re|ve|au):(.*)\]$/i;

export function parseLyrics(raw: string, preferSynced = false): ParsedLyrics {
  const text = (raw || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  if (!text.trim()) return { synced: false, lines: [], offset: 0 };
  const rawLines = text.split('\n');
  let offset = 0;
  const timed: LyricLine[] = [];
  const plain: string[] = [];

  for (const line of rawLines) {
    const trimmed = line.trim();
    if (!trimmed) {
      if (timed.length === 0) plain.push('');
      continue;
    }
    const meta = trimmed.match(META_RE);
    if (meta) {
      if (meta[1].toLowerCase() === 'offset') {
        const ms = parseInt(meta[2], 10);
        if (Number.isFinite(ms)) offset = ms;
      }
      continue;
    }
    TIME_RE.lastIndex = 0;
    const stamps: number[] = [];
    let m: RegExpExecArray | null;
    let lastEnd = 0;
    while ((m = TIME_RE.exec(trimmed)) !== null) {
      if (m.index !== lastEnd) break;
      lastEnd = TIME_RE.lastIndex;
      const min = parseInt(m[1], 10);
      const sec = parseInt(m[2], 10);
      const fracRaw = m[3] || '';
      const frac = fracRaw ? parseInt(fracRaw.padEnd(3, '0').slice(0, 3), 10) / 1000 : 0;
      stamps.push(min * 60 + sec + frac);
    }
    if (stamps.length > 0) {
      const content = trimmed.slice(lastEnd).trim();
      for (const t of stamps) timed.push({ time: t, text: content });
    } else {
      plain.push(trimmed);
    }
  }

  if (timed.length > 0) {
    timed.sort((a, b) => (a.time ?? 0) - (b.time ?? 0));
    const adjusted = offset !== 0 ? timed.map((l) => ({ ...l, time: (l.time ?? 0) - offset / 1000 })) : timed;
    return { synced: true, lines: adjusted, offset };
  }
  return { synced: preferSynced && false, lines: plain.map((t) => ({ time: null, text: t })), offset };
}

export function activeLyricIndex(lines: LyricLine[], currentTime: number): number {
  let lo = 0;
  let hi = lines.length - 1;
  let ans = -1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    const t = lines[mid].time;
    if (t !== null && t <= currentTime + 0.15) {
      ans = mid;
      lo = mid + 1;
    } else {
      hi = mid - 1;
    }
  }
  return ans;
}
