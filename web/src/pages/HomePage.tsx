import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  ArrowRight, Disc3, FolderOpen, HardDrive, LoaderCircle, RefreshCw, ScanLine, Sparkles, WandSparkles,
} from 'lucide-react';
import { api } from '../api';
import type { HomeResponse, ProfileResponse, ScanStatus, Track } from '../types';
import { useAuth } from '../context/AuthContext';
import { usePlayer } from '../context/PlayerContext';
import { useToast } from '../context/ToastContext';
import { useFavorites } from '../context/FavoritesContext';
import { greeting, formatBytes, formatDate, formatTotalDuration } from '../lib/format';
import { Artwork } from '../components/Artwork';
import { PlayActions } from '../components/PlayActions';
import { RecentCard, AlbumCard } from '../components/Cards';
import { SectionHeader } from '../components/SectionHeader';
import { TrackTable } from '../components/TrackTable';
import { EmptyState } from '../components/EmptyState';

const PHASE_LABEL: Record<string, string> = {
  walking: '正在查找音乐文件…',
  probing: '正在读取歌曲信息',
  finalizing: '正在整理专辑、文件夹与封面…',
  done: '扫描完成',
  error: '扫描中断',
};

function ScanCard({ data, onStart, starting, admin }: { data: HomeResponse; onStart: () => void; starting: boolean; admin: boolean }) {
  const { stats, scan } = data;
  const pct = scan.total > 0 ? Math.min(100, Math.round((scan.processed / scan.total) * 100)) : 0;
  return (
    <section className="library-card" aria-label="音乐库状态">
      <div className="library-card__head">
        <div className="library-card__title">
          <span className="library-card__icon"><HardDrive size={17} /></span>
          <div>
            <strong>音乐库</strong>
            <span>{scan.running ? PHASE_LABEL[scan.phase] || '正在扫描' : `上次扫描 · ${formatDate(scan.last_scan_at)}`}</span>
          </div>
        </div>
        {admin ? (
          <button type="button" className="btn btn--secondary btn--sm" onClick={onStart} disabled={scan.running || starting}>
            {scan.running || starting ? <LoaderCircle size={15} className="spin" /> : <ScanLine size={15} />}
            {scan.running ? '扫描中' : '扫描音乐库'}
          </button>
        ) : (
          <span className="library-card__admin-note">仅管理员可扫描</span>
        )}
      </div>

      {scan.running ? (
        <div className="scan-progress" aria-live="polite">
          <div className="scan-progress__bar"><span style={{ width: `${scan.total > 0 ? pct : 12}%` }} /></div>
          <div className="scan-progress__text">
            <span>{scan.total > 0 ? `${scan.processed} / ${scan.total} 首` : '正在遍历文件夹'}</span>
            <span>{scan.total > 0 ? `${pct}%` : ''}</span>
          </div>
        </div>
      ) : (
        <div className="library-stats">
          <div><strong>{stats.tracks.toLocaleString('zh-CN')}</strong><span>歌曲</span></div>
          <div><strong>{stats.albums.toLocaleString('zh-CN')}</strong><span>专辑</span></div>
          <div><strong>{stats.artists.toLocaleString('zh-CN')}</strong><span>歌手</span></div>
          <div><strong>{stats.folders.toLocaleString('zh-CN')}</strong><span>文件夹</span></div>
        </div>
      )}

      {!scan.running && scan.last_error && scan.phase === 'error' && (
        <div className="inline-error">上次扫描失败：{scan.last_error}</div>
      )}
      <div className="library-card__foot">
        <span>{stats.total_duration_ms > 0 ? `${formatTotalDuration(stats.total_duration_ms)} · ${formatBytes(stats.total_size_bytes)}` : '扫描后在这里查看曲库概况'}</span>
      </div>
    </section>
  );
}

export function HomePage() {
  const { user } = useAuth();
  const player = usePlayer();
  const { success, error: toastError } = useToast();
  const { version: favVersion } = useFavorites();
  const [data, setData] = useState<HomeResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [starting, setStarting] = useState(false);
  const [roamBusy, setRoamBusy] = useState(false);
  const [fatal, setFatal] = useState<string | null>(null);
  const favVersionRef = useRef(favVersion);

  const load = useCallback(async (silent = false) => {
    if (!silent) setLoading(true);
    try {
      const res = await api<HomeResponse>('/home');
      setData(res);
      setFatal(null);
    } catch (e) {
      if (!silent) setFatal(e instanceof Error ? e.message : '加载失败');
    } finally {
      if (!silent) setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    const onRecent = () => void load(true);
    window.addEventListener('lyra:recent-updated', onRecent);
    return () => window.removeEventListener('lyra:recent-updated', onRecent);
  }, [load]);

  useEffect(() => {
    if (favVersionRef.current !== favVersion) {
      favVersionRef.current = favVersion;
      void load(true);
    }
  }, [favVersion, load]);

  const scanRunning = !!data?.scan.running;
  useEffect(() => {
    if (!scanRunning) return;
    let stopped = false;
    const tick = async () => {
      try {
        const st = await api<ScanStatus>('/scan/status');
        if (stopped) return;
        setData((prev) => (prev ? { ...prev, scan: st } : prev));
        if (!st.running) {
          const fresh = await api<HomeResponse>('/home');
          if (stopped) return;
          setData(fresh);
          if (st.phase === 'done') {
            const bits = [`新增 ${st.added} 首`, `更新 ${st.updated} 首`];
            if (st.removed > 0) bits.push(`移除 ${st.removed} 首`);
            if (st.failed > 0) bits.push(`跳过 ${st.failed} 个文件`);
            success(`扫描完成：${bits.join('，')}`);
          } else if (st.phase === 'error') {
            toastError(`扫描失败：${st.last_error || '未知错误'}`);
          }
        }
      } catch {
        /* transient error: keep polling */
      }
    };
    const id = window.setInterval(() => void tick(), 1000);
    return () => {
      stopped = true;
      window.clearInterval(id);
    };
  }, [scanRunning, success, toastError]);

  const startScan = async () => {
    setStarting(true);
    try {
      const st = await api<ScanStatus>('/scan', { method: 'POST', body: {} });
      setData((prev) => (prev ? { ...prev, scan: st } : prev));
      success('已开始扫描音乐库，机械盘会短暂工作');
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法开始扫描');
      void load(true);
    } finally {
      setStarting(false);
    }
  };

  const roam = async () => {
    if (roamBusy) return;
    setRoamBusy(true);
    try {
      const res = await api<{ tracks: Track[] }>('/roam?limit=30');
      if (!res.tracks.length) {
        toastError('曲库里还没有音乐，先扫描一下吧');
        return;
      }
      player.playCollection(res.tracks, 0, { shuffle: false, label: '漫游' });
    } catch (e) {
      toastError(e instanceof Error ? e.message : '漫游选曲失败');
    } finally {
      setRoamBusy(false);
    }
  };

  const playAllFavorites = async (shuffle: boolean) => {
    try {
      const res = await api<ProfileResponse>('/me/profile');
      if (!res.tracks.length) {
        toastError('还没有收藏歌曲');
        return;
      }
      player.playCollection(res.tracks, 0, { shuffle, label: '我的收藏' });
    } catch (e) {
      toastError(e instanceof Error ? e.message : '无法加载收藏');
    }
  };

  if (loading && !data) {
    return (
      <div className="page home-page">
        <div className="skeleton skeleton--title" />
        <div className="skeleton skeleton--hero" />
        <div className="skeleton-grid">{[0, 1, 2, 3, 4].map((i) => <div key={i} className="skeleton skeleton--card" />)}</div>
      </div>
    );
  }

  if (fatal && !data) {
    return (
      <div className="page">
        <EmptyState
          icon={<Disc3 size={28} />}
          title="无法加载首页"
          description={fatal}
          action={<button type="button" className="btn btn--primary" onClick={() => void load()}><RefreshCw size={16} /> 重试</button>}
        />
      </div>
    );
  }

  if (!data) return null;

  const { stats, scan, recent, favorites, favorite_albums: favAlbums, favorite_folders: favFolders, recent_albums: recentAlbums } = data;
  const admin = user?.role === 'admin';
  const empty = stats.tracks === 0;
  const favCollections = [
    ...favAlbums.map((a) => ({
      key: `album-${a.id}`, to: `/albums/${a.id}`, kind: 'album' as const,
      title: a.title, sub: `${a.album_artist} · ${a.track_count} 首`, cover: a.cover_url, seed: `${a.title}-${a.album_artist}`,
    })),
    ...favFolders.map((f) => ({
      key: `folder-${f.id}`, to: `/folders/${f.id}`, kind: 'folder' as const,
      title: f.name, sub: `文件夹 · ${f.total_count} 首`, cover: f.cover_url, seed: f.path || f.name,
    })),
  ];
  const stack = [
    ...recentAlbums.map((a) => ({ src: a.cover_url, seed: `${a.title}-${a.album_artist}`, title: a.title })),
    ...recent.map((t) => ({ src: t.cover_url, seed: `${t.album}-${t.artist}`, title: t.title })),
    ...favorites.map((t) => ({ src: t.cover_url, seed: `${t.album}-${t.artist}`, title: t.title })),
  ].slice(0, 3);
  while (stack.length < 3) stack.push({ src: '', seed: `lyra-${stack.length}`, title: 'Lyra' });

  return (
    <div className="page home-page">
      <div className="home-head">
        <div className="home-head__copy">
          <div className="eyebrow">家庭音乐库</div>
          <h1 className="page-title">{greeting()}，{user?.display_name}</h1>
          <p className="page-subtitle">今天想听点什么？</p>
        </div>
        <ScanCard data={data} onStart={() => void startScan()} starting={starting} admin={admin} />
      </div>

      {empty ? (
        <section className="onboarding-card">
          <div className="onboarding-card__art" aria-hidden="true">
            <span className="onboarding-ring onboarding-ring--a" />
            <span className="onboarding-ring onboarding-ring--b" />
            <span className="onboarding-icon"><FolderOpen size={34} /></span>
          </div>
          <div className="onboarding-card__body">
            <h2>{scan.running ? '正在整理你的音乐库…' : stats.initialized ? '这次扫描没有找到音乐文件' : '把音乐放进文件夹，剩下的交给 Lyra'}</h2>
            <p>
              {scan.running
                ? '正在读取标签、封面与歌词，并把缓存写入固态硬盘。完成后页面会自动刷新。'
                : stats.initialized
                  ? '请确认挂载的音乐目录里有受支持的音频文件（FLAC、MP3、M4A、OGG、WAV、APE、WMA、DSF 等），然后重新扫描。'
                  : '把音乐文件夹以只读方式挂载到 /music。Lyra 启动时不会主动读取它，只有你点击「扫描音乐库」或开始播放时才会唤醒机械盘。'}
            </p>
            {!scan.running && admin && (
              <button type="button" className="btn btn--primary btn--lg" onClick={() => void startScan()} disabled={starting}>
                {starting ? <LoaderCircle size={18} className="spin" /> : <ScanLine size={18} />}
                {stats.initialized ? '重新扫描音乐库' : '扫描音乐库'}
              </button>
            )}
            {!admin && <span className="library-card__admin-note">请联系管理员扫描音乐库</span>}
            <div className="onboarding-card__hint">
              <Sparkles size={15} /> 扫描会唤醒机械盘；日常浏览、封面、歌词和搜索只读固态硬盘上的缓存。
            </div>
          </div>
        </section>
      ) : (
        <>
          <section className="roam-hero">
            <div className="roam-hero__content">
              <div className="eyebrow eyebrow--light"><Sparkles size={14} /> 漫游 · ROAM</div>
              <h2>把选择交给耳朵。</h2>
              <p>从曲库中随机挑选最多 30 首，优先避开最近常听的歌。下一首，永远有点意外。</p>
              <div className="roam-hero__actions">
                <button type="button" className="btn btn--light btn--lg" onClick={() => void roam()} disabled={roamBusy}>
                  {roamBusy ? <LoaderCircle size={18} className="spin" /> : <WandSparkles size={18} />}
                  开始漫游
                </button>
                <button type="button" className="btn btn--glass btn--lg" onClick={() => void roam()} disabled={roamBusy}>
                  <RefreshCw size={17} /> 换一批
                </button>
              </div>
              <div className="roam-hero__meta">
                曲库 {stats.tracks.toLocaleString('zh-CN')} 首 · 每次最多 30 首
                {player.sourceLabel === '漫游' && player.current && <span className="roam-live"><span className="eq eq--playing eq--light"><i /><i /><i /></span> 漫游进行中</span>}
              </div>
            </div>
            <div className="roam-hero__art" aria-hidden="true">
              <div className="roam-orbit roam-orbit--a" />
              <div className="roam-orbit roam-orbit--b" />
              {stack.map((item, i) => (
                <div key={i} className={`roam-cover roam-cover--${i + 1}`}>
                  <Artwork src={item.src} seed={item.seed} rounded="lg" size="fill" />
                </div>
              ))}
            </div>
          </section>

          {favCollections.length > 0 && (
            <section className="home-section home-section--fav-strip">
              <SectionHeader
                title="收藏的专辑与文件夹"
                subtitle="整张收藏，一点即听"
                action={<Link to="/me" className="text-link">管理收藏 <ArrowRight size={15} /></Link>}
              />
              <div className="h-scroll fav-strip" role="list" aria-label="收藏的专辑与文件夹">
                {favCollections.map((item) => (
                  <Link key={item.key} to={item.to} className={`fav-mini fav-mini--${item.kind}`} role="listitem" title={item.title}>
                    <span className="fav-mini__art">
                      <Artwork src={item.cover} seed={item.seed} rounded="md" size="fill" />
                      <span className="fav-mini__kind" aria-hidden="true">
                        {item.kind === 'folder' ? <FolderOpen size={10} /> : <Disc3 size={10} />}
                      </span>
                    </span>
                    <span className="fav-mini__meta">
                      <span className="fav-mini__title">{item.title}</span>
                      <span className="fav-mini__sub">{item.sub}</span>
                    </span>
                  </Link>
                ))}
              </div>
            </section>
          )}

          {recent.length > 0 && (
            <section className="home-section">
              <SectionHeader
                title="最近播放"
                subtitle="回到上次听到的地方"
                action={
                  <PlayActions
                    size="sm"
                    onOrder={() => player.playCollection(recent, 0, { shuffle: false, label: '最近播放' })}
                    onShuffle={() => player.playCollection(recent, 0, { shuffle: true, label: '最近播放' })}
                  />
                }
              />
              <div className="h-scroll" role="list" aria-label="最近播放">
                {recent.map((track, i) => (
                  <div role="listitem" key={track.id}>
                    <RecentCard
                      track={track}
                      active={player.current?.id === track.id}
                      playing={player.isPlaying}
                      onPlay={() => player.playCollection(recent, i, { shuffle: false, label: '最近播放' })}
                    />
                  </div>
                ))}
              </div>
            </section>
          )}

          {favorites.length > 0 && (
            <section className="home-section">
              <SectionHeader
                title="你的收藏"
                subtitle={`${favorites.length < 8 ? favorites.length : stats.tracks ? '最近的收藏' : ''}`}
                action={
                  <div className="section-actions">
                    <PlayActions size="sm" onOrder={() => void playAllFavorites(false)} onShuffle={() => void playAllFavorites(true)} />
                    <Link to="/me" className="text-link">我的主页 <ArrowRight size={15} /></Link>
                  </div>
                }
              />
              <TrackTable
                tracks={favorites}
                showAlbum
                onPlay={(i) => player.playCollection(favorites, i, { shuffle: false, label: '我的收藏' })}
              />
            </section>
          )}

          {recentAlbums.length > 0 && (
            <section className="home-section">
              <SectionHeader
                title="最近加入"
                subtitle="新扫描进来的专辑"
                action={<Link to="/albums" className="text-link">全部专辑 <ArrowRight size={15} /></Link>}
              />
              <div className="card-grid">
                {recentAlbums.map((album) => <AlbumCard key={album.id} album={album} />)}
              </div>
            </section>
          )}
        </>
      )}
    </div>
  );
}
