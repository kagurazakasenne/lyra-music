import { useState, type ReactNode } from 'react';
import { Check, Copy, FileAudio2, FolderOpen, HardDrive, Info } from 'lucide-react';
import type { Track, TrackDetail } from '../types';
import {
  formatBitrate, formatBytes, formatChannels, formatDate, formatDuration, formatSampleRate, formatTotalDuration,
} from '../lib/format';
import { useToast } from '../context/ToastContext';

interface TrackInfoProps {
  track: Track;
  detail: TrackDetail | null;
  loading?: boolean;
  error?: string | null;
  compact?: boolean;
}

function Row({ label, children, mono = false }: { label: string; children: ReactNode; mono?: boolean }) {
  return (
    <div className="info-row">
      <dt>{label}</dt>
      <dd className={mono ? 'mono' : ''}>{children}</dd>
    </div>
  );
}

function lyricsSourceLabel(source: string): string {
  switch (source) {
    case 'lrc': return '外挂 LRC 同步歌词';
    case 'embedded': return '内嵌歌词';
    case 'txt': return '外挂文本歌词';
    default: return '未找到歌词';
  }
}

export function TrackInfo({ track, detail, loading, error, compact = false }: TrackInfoProps) {
  const { success } = useToast();
  const [copied, setCopied] = useState(false);
  const data = detail || null;
  const location = data?.absolute_path || `/music/${track.file_path}`;

  const copyPath = async () => {
    try {
      await navigator.clipboard.writeText(location);
      setCopied(true);
      success('已复制存放位置');
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      /* clipboard may be blocked on http origins */
    }
  };

  return (
    <div className={`track-info ${compact ? 'track-info--compact' : ''}`}>
      <div className="track-info__hero">
        <div className="track-info__art">
          {track.cover_url ? <img src={track.cover_url} alt="" /> : <div className="artwork__fallback"><FileAudio2 size={24} /></div>}
        </div>
        <div className="track-info__headline">
          <div className="eyebrow">歌曲信息</div>
          <h3>{track.title}</h3>
          <p>{track.artist} · {track.album}</p>
          <div className="chip-row">
            <span className="chip chip--accent">{track.format}</span>
            {track.needs_transcode && <span className="chip">按需转码</span>}
            {track.has_lyrics && <span className="chip">含歌词</span>}
          </div>
        </div>
      </div>

      {loading && <div className="info-loading">正在读取完整信息…</div>}
      {error && <div className="inline-error">{error}</div>}

      <div className="info-section">
        <div className="info-section__title"><HardDrive size={15} /> 存放位置</div>
        <div className="path-box">
          <FolderOpen size={16} />
          <code>{location}</code>
          <button type="button" className="icon-btn icon-btn--sm" onClick={copyPath} aria-label="复制存放位置" title="复制存放位置">
            {copied ? <Check size={15} /> : <Copy size={15} />}
          </button>
        </div>
        <div className="info-hint">容器内路径，对应飞牛上的音乐目录挂载（只读）。</div>
      </div>

      <div className="info-section">
        <div className="info-section__title"><Info size={15} /> 音频属性</div>
        <dl className="info-grid">
          <Row label="时长">{formatDuration(track.duration_ms)}</Row>
          <Row label="文件格式">{track.format} · {track.container}</Row>
          <Row label="编码">{track.codec || '—'}</Row>
          <Row label="码率">{formatBitrate(track.bitrate)}</Row>
          <Row label="采样率">{formatSampleRate(track.sample_rate)}</Row>
          <Row label="位深">{track.bit_depth ? `${track.bit_depth} bit` : '—'}</Row>
          <Row label="声道">{formatChannels(track.channels)}</Row>
          <Row label="文件大小">{formatBytes(track.file_size)}</Row>
          <Row label="播放方式">{track.needs_transcode ? '按需转码并缓存（仅首次）' : '浏览器直接播放'}</Row>
          <Row label="歌词">{lyricsSourceLabel(data?.lyrics_source || '')}</Row>
        </dl>
      </div>

      <div className="info-section">
        <div className="info-section__title">曲目资料</div>
        <dl className="info-grid">
          <Row label="专辑">{track.album}</Row>
          <Row label="专辑艺人">{track.album_artist}</Row>
          <Row label="风格">{track.genre}</Row>
          <Row label="年份">{track.year || '—'}</Row>
          <Row label="曲目">{track.disc_no > 1 ? `第 ${track.disc_no} 碟 · 第 ${track.track_no || '—'} 首` : track.track_no ? `第 ${track.track_no} 首` : '—'}</Row>
          <Row label="加入曲库">{data ? formatDate(data.added_at) : '—'}</Row>
          <Row label="文件夹">{track.folder_path || '音乐库根目录'}</Row>
          <Row label="相对路径" mono>{track.file_path}</Row>
        </dl>
      </div>
    </div>
  );
}

export function TrackInfoModalContent({ track }: { track: Track }) {
  return <TrackInfo track={track} detail={null} loading={false} />;
}

export { formatTotalDuration };
