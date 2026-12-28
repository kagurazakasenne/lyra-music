import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { AudioLines, Disc3, FolderOpen, LoaderCircle, Mic2, Music2, Search, SearchX, X } from 'lucide-react';
import { api } from '../api';
import type { SearchResponse } from '../types';
import { usePlayer } from '../context/PlayerContext';
import { PlayActions } from '../components/PlayActions';
import { TrackTable } from '../components/TrackTable';
import { AlbumCard, ArtistCard } from '../components/Cards';
import { SectionHeader } from '../components/SectionHeader';
import { EmptyState } from '../components/EmptyState';
import { Artwork } from '../components/Artwork';

export function SearchPage() {
  const [params, setParams] = useSearchParams();
  const location = useLocation();
  const player = usePlayer();
  const initial = params.get('q') || '';
  const [query, setQuery] = useState(initial);
  const [result, setResult] = useState<SearchResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const seqRef = useRef(0);

  useEffect(() => {
    const focus = new URLSearchParams(location.search).get('focus');
    if (focus || !initial) {
      inputRef.current?.focus({ preventScroll: true });
    }
    // Only on mount / navigation with explicit focus.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [location.key]);

  const runSearch = useCallback(async (q: string) => {
    const seq = ++seqRef.current;
    if (!q) {
      setResult(null);
      setError(null);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const res = await api<SearchResponse>(`/search?q=${encodeURIComponent(q)}&limit=20`);
      if (seq === seqRef.current) setResult(res);
    } catch (e) {
      if (seq === seqRef.current) {
        setError(e instanceof Error ? e.message : '搜索失败');
        setResult(null);
      }
    } finally {
      if (seq === seqRef.current) setLoading(false);
    }
  }, []);

  useEffect(() => {
    const q = query.trim();
    const timer = window.setTimeout(() => {
      if (q !== (params.get('q') || '')) {
        setParams(q ? { q } : {}, { replace: true });
      }
      void runSearch(q);
    }, 260);
    return () => window.clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [query]);

  const clear = () => {
    setQuery('');
    setResult(null);
    inputRef.current?.focus();
  };

  const total = result ? result.tracks.length + result.albums.length + result.artists.length + result.genres.length + result.folders.length : 0;
  const q = query.trim();
  const label = `搜索 · ${q}`;

  return (
    <div className="page search-page">
      <header className="page-head page-head--search">
        <div>
          <div className="eyebrow">搜索</div>
          <h1 className="page-title">想听什么？</h1>
          <p className="page-subtitle">搜索歌曲、歌手、专辑、风格或文件夹。只查询本地索引，不会唤醒机械盘。</p>
        </div>
      </header>

      <div className={`search-box ${loading ? 'is-loading' : ''}`}>
        <Search size={21} aria-hidden="true" />
        <input
          ref={inputRef}
          type="search"
          className="search-input"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="搜索歌名、歌手、专辑、风格或文件夹…"
          aria-label="搜索音乐库"
          autoComplete="off"
          spellCheck={false}
          enterKeyHint="search"
        />
        {loading && <LoaderCircle size={18} className="spin search-spinner" aria-hidden="true" />}
        {query && !loading && (
          <button type="button" className="icon-btn icon-btn--sm search-clear" onClick={clear} aria-label="清空搜索">
            <X size={17} />
          </button>
        )}
      </div>

      {!q && (
        <div className="search-intro">
          <div className="search-intro__art" aria-hidden="true">
            <span className="search-orbit search-orbit--a" />
            <span className="search-orbit search-orbit--b" />
            <Search size={34} />
          </div>
          <h2>输入一个关键词开始寻找</h2>
          <p>可以试试歌名的一部分、歌手的名字，或者「爵士」「原声」这样的风格词。结果会按歌曲、专辑、歌手、风格和文件夹分组呈现。</p>
          <div className="search-tips">
            <span><Music2 size={14} /> 歌曲</span>
            <span><Disc3 size={14} /> 专辑</span>
            <span><Mic2 size={14} /> 歌手</span>
            <span><AudioLines size={14} /> 风格</span>
            <span><FolderOpen size={14} /> 文件夹</span>
          </div>
        </div>
      )}

      {q && error && (
        <EmptyState icon={<SearchX size={28} />} title="搜索出错了" description={error} action={<button type="button" className="btn btn--primary" onClick={() => void runSearch(q)}>重试</button>} />
      )}

      {q && !error && !loading && result && total === 0 && (
        <EmptyState
          icon={<SearchX size={30} />}
          title={`没有找到「${q}」`}
          description="换一个更短的关键词试试，或者确认音乐库已经扫描完成。"
        />
      )}

      {q && result && total > 0 && (
        <div className="search-results">
          <div className="search-summary">
            <span>找到 {total} 组相关结果</span>
            <span className="search-summary__q">「{q}」</span>
          </div>

          {result.tracks.length > 0 && (
            <section className="detail-section">
              <SectionHeader
                title="歌曲"
                subtitle={`${result.tracks.length} 首`}
                action={
                  <PlayActions
                    size="sm"
                    onOrder={() => player.playCollection(result.tracks, 0, { shuffle: false, label })}
                    onShuffle={() => player.playCollection(result.tracks, 0, { shuffle: true, label })}
                  />
                }
              />
              <TrackTable
                tracks={result.tracks}
                showAlbum
                onPlay={(i) => player.playCollection(result.tracks, i, { shuffle: false, label })}
              />
            </section>
          )}

          {result.albums.length > 0 && (
            <section className="detail-section">
              <SectionHeader title="专辑" subtitle={`${result.albums.length} 张`} />
              <div className="card-grid">
                {result.albums.map((album) => <AlbumCard key={album.id} album={album} />)}
              </div>
            </section>
          )}

          {result.artists.length > 0 && (
            <section className="detail-section">
              <SectionHeader title="歌手" subtitle={`${result.artists.length} 位`} />
              <div className="card-grid card-grid--artists">
                {result.artists.map((artist) => <ArtistCard key={artist.id} artist={artist} />)}
              </div>
            </section>
          )}

          {result.genres.length > 0 && (
            <section className="detail-section">
              <SectionHeader title="风格" subtitle={`${result.genres.length} 种`} />
              <div className="result-chips">
                {result.genres.map((genre) => (
                  <Link key={genre.id} to={`/genres/${genre.id}`} className="result-chip">
                    <AudioLines size={15} /> {genre.name} <span>{genre.track_count}</span>
                  </Link>
                ))}
              </div>
            </section>
          )}

          {result.folders.length > 0 && (
            <section className="detail-section">
              <SectionHeader title="文件夹" subtitle={`${result.folders.length} 个`} />
              <div className="folder-results">
                {result.folders.map((folder) => (
                  <Link key={folder.id} to={`/folders/${folder.id}`} className="folder-result">
                    <Artwork src={folder.cover_url} seed={folder.path || folder.name} rounded="md" size="sm" />
                    <span className="folder-result__text">
                      <strong>{folder.name}</strong>
                      <span>/{folder.path} · {folder.total_count} 首</span>
                    </span>
                  </Link>
                ))}
              </div>
            </section>
          )}
        </div>
      )}
    </div>
  );
}
