import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ChevronRight, FolderOpen, Home, LoaderCircle } from 'lucide-react';
import { api } from '../api';
import type { FolderDetail, Track } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import { Artwork } from '../components/Artwork';
import { PlayActions } from '../components/PlayActions';
import { FolderCard } from '../components/Cards';
import { TrackTable } from '../components/TrackTable';
import { SectionHeader } from '../components/SectionHeader';
import { EmptyState } from '../components/EmptyState';

export function FolderPage() {
  const { id } = useParams();
  const player = usePlayer();
  const { error: toastError } = useToast();
  const [data, setData] = useState<FolderDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [notScanned, setNotScanned] = useState(false);
  const [fatal, setFatal] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setFatal(null);
    setNotScanned(false);
    try {
      const path = id ? `/folders/${id}` : '/folders/root';
      const res = await api<FolderDetail>(path);
      setData(res);
    } catch (e) {
      const msg = e instanceof Error ? e.message : '无法读取文件夹';
      if (!id) setNotScanned(true);
      else setFatal(msg);
      setData(null);
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    void load();
  }, [load]);

  const playFolder = async (shuffle: boolean) => {
    if (!data || busy) return;
    setBusy(shuffle ? 'shuffle' : 'order');
    try {
      const res = await api<{ tracks: Track[] }>(`/folders/${data.folder.id}/tracks`);
      if (!res.tracks.length) {
        toastError('这个文件夹里还没有歌曲');
        return;
      }
      player.playCollection(res.tracks, 0, { shuffle, label: `文件夹 · ${data.folder.name}` });
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法播放文件夹');
    } finally {
      setBusy(null);
    }
  };

  if (loading) {
    return (
      <div className="page">
        <div className="skeleton skeleton--hero" />
        <div className="skeleton-grid">{[0, 1, 2, 3].map((i) => <div key={i} className="skeleton skeleton--card" />)}</div>
      </div>
    );
  }

  if (notScanned) {
    return (
      <div className="page">
        <EmptyState
          icon={<FolderOpen size={30} />}
          title="音乐库尚未扫描"
          description="Lyra 不会在启动时自动读取音乐目录。到首页手动点击「扫描音乐库」，之后就能在这里按文件夹浏览。"
          action={<Link to="/" className="btn btn--primary"><Home size={16} /> 去首页扫描</Link>}
        />
      </div>
    );
  }

  if (fatal || !data) {
    return (
      <div className="page">
        <EmptyState
          icon={<FolderOpen size={30} />}
          title="找不到这个文件夹"
          description={fatal || '它可能已在最近一次扫描中被移动或删除。'}
          action={<Link to="/folders" className="btn btn--primary">返回文件夹</Link>}
        />
      </div>
    );
  }

  const { folder, breadcrumbs, children, tracks } = data;

  return (
    <div className="page folder-page">
      <nav className="breadcrumbs" aria-label="文件夹路径">
        {breadcrumbs.map((b, i) => {
          const last = i === breadcrumbs.length - 1;
          const to = b.id === breadcrumbs[0]?.id ? '/folders' : `/folders/${b.id}`;
          return (
            <span key={b.id} className="breadcrumb">
              {last ? <span className="breadcrumb__current">{b.name}</span> : <Link to={to}>{b.name}</Link>}
              {!last && <ChevronRight size={14} aria-hidden="true" />}
            </span>
          );
        })}
      </nav>

      <section className="detail-hero">
        <div className="detail-hero__art detail-hero__art--folder">
          <Artwork src={folder.cover_url} seed={folder.path || folder.name} rounded="lg" size="fill" priority />
          <span className="detail-hero__badge"><FolderOpen size={15} /> 文件夹</span>
        </div>
        <div className="detail-hero__body">
          <div className="eyebrow">文件夹</div>
          <h1 className="detail-title">{folder.name}</h1>
          <p className="detail-sub">
            {folder.total_count} 首歌曲（含子文件夹）
            {folder.child_count > 0 ? ` · ${folder.child_count} 个子文件夹` : ''}
            {folder.path ? ` · /${folder.path}` : ' · 根目录'}
          </p>
          <PlayActions
            size="lg"
            onOrder={() => void playFolder(false)}
            onShuffle={() => void playFolder(true)}
            disabled={folder.total_count === 0 || busy !== null}
          />
          {folder.child_count > 0 && (
            <p className="detail-hint">「顺序播放 / 随机播放」会播放整个文件夹及其所有子文件夹中的 {folder.total_count} 首歌曲。</p>
          )}
        </div>
      </section>

      {children.length > 0 && (
        <section className="detail-section">
          <SectionHeader title="子文件夹" subtitle={`${children.length} 个`} />
          <div className="card-grid">
            {children.map((child) => <FolderCard key={child.id} folder={child} />)}
          </div>
        </section>
      )}

      {/* When a folder only holds sub-folders the grid above is the content;
          an empty "songs here" box would just be noise. */}
      {(tracks.length > 0 || children.length === 0) && (
        <section className="detail-section">
          <SectionHeader
            title="此文件夹中的歌曲"
            subtitle={children.length > 0 ? `仅列出当前目录的 ${tracks.length} 首，播放整个文件夹请使用上方按钮` : `${tracks.length} 首`}
          />
          {tracks.length > 0 ? (
            <TrackTable
              tracks={tracks}
              showAlbum
              onPlay={(i) => player.playCollection(tracks, i, { shuffle: false, label: `文件夹 · ${folder.name}` })}
            />
          ) : (
            <EmptyState
              compact
              icon={<FolderOpen size={26} />}
              title="这个文件夹是空的"
              description="目录里暂时没有可播放的歌曲。"
            />
          )}
        </section>
      )}

      {busy && (
        <div className="floating-busy"><LoaderCircle size={16} className="spin" /> 正在准备播放列表…</div>
      )}
    </div>
  );
}
