import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertCircle, Check, Database, FolderPlus, HardDrive, LoaderCircle, Lock, Plus, RefreshCw, ShieldCheck, Trash2, Zap,
} from 'lucide-react';
import { api } from '../api';
import type { CacheStatus, HealthInfo, LibrarySettings, RootSetting } from '../types';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { EmptyState } from '../components/EmptyState';
import { formatBytes } from '../lib/format';

interface DraftRoot extends RootSetting {
  key: string;
}

const HOT_PRESETS = [512, 1024, 2048, 4096, 8192, 16384];

function rootKey(rs: RootSetting) {
  return rs.path;
}

export function SettingsPage() {
  const { user } = useAuth();
  const { success, error: toastError } = useToast();
  const isAdmin = user?.role === 'admin';

  const [settings, setSettings] = useState<LibrarySettings | null>(null);
  const [cache, setCache] = useState<CacheStatus | null>(null);
  const [health, setHealth] = useState<HealthInfo | null>(null);
  const [loading, setLoading] = useState(true);
  const [fatal, setFatal] = useState<string | null>(null);

  // Library roots draft
  const [draft, setDraft] = useState<DraftRoot[]>([]);
  const [customPath, setCustomPath] = useState('');
  const [customName, setCustomName] = useState('');
  const [savingRoots, setSavingRoots] = useState(false);
  const [rootsError, setRootsError] = useState('');
  const [scanBusy, setScanBusy] = useState(false);

  // SSD hot cache form
  const [hotEnabled, setHotEnabled] = useState(true);
  const [hotLimit, setHotLimit] = useState(2048);
  const [savingCache, setSavingCache] = useState(false);
  const [prefetchBusy, setPrefetchBusy] = useState<string | null>(null);
  const [cacheError, setCacheError] = useState('');
  const dirtyRef = useRef(false);

  const applySettings = useCallback((s: LibrarySettings) => {
    setSettings(s);
    if (!dirtyRef.current) {
      setDraft(s.roots.map((r) => ({ path: r.path, name: r.name, key: rootKey({ path: r.path, name: r.name }) })));
    }
  }, []);

  const load = useCallback(async (silent = false) => {
    if (!isAdmin) {
      setLoading(false);
      return;
    }
    if (!silent) setLoading(true);
    try {
      const [s, c, h] = await Promise.all([
        api<LibrarySettings>('/settings/library'),
        api<CacheStatus>('/cache/status'),
        api<HealthInfo>('/health'),
      ]);
      applySettings(s);
      setCache(c);
      setHealth(h);
      setHotEnabled(c.enabled);
      setHotLimit(Math.max(64, Math.round((c.limit_bytes || 2048 * 1024 * 1024) / (1024 * 1024))));
      setFatal(null);
    } catch (e) {
      if (!silent) setFatal(e instanceof Error ? e.message : '加载设置失败');
    } finally {
      if (!silent) setLoading(false);
    }
  }, [applySettings, isAdmin]);

  useEffect(() => {
    void load();
  }, [load]);

  const scanning = settings?.scan.running ?? false;
  const prefetching = cache?.prefetch.running ?? false;

  // Poll while a scan or a prefetch job is in progress.
  useEffect(() => {
    if (!isAdmin || (!scanning && !prefetching)) return;
    const t = window.setInterval(() => void load(true), 1000);
    return () => window.clearInterval(t);
  }, [isAdmin, scanning, prefetching, load]);

  const candidateState = useMemo(() => {
    const map = new Map<string, { inDraft: boolean; root?: LibrarySettings['roots'][number] }>();
    const selected = new Set(draft.map((d) => d.path));
    for (const c of settings?.candidates ?? []) {
      map.set(c.path, { inDraft: selected.has(c.path), root: settings?.roots.find((r) => r.path === c.path) });
    }
    return map;
  }, [settings, draft]);

  const addRoot = (path: string, name = '') => {
    const clean = path.trim();
    if (!clean) return;
    if (!clean.startsWith('/')) {
      setRootsError('请填写容器内的绝对路径，例如 /music2');
      return;
    }
    if (draft.some((d) => d.path === clean)) {
      setRootsError('这个目录已经在列表里了');
      return;
    }
    setRootsError('');
    dirtyRef.current = true;
    setDraft((prev) => [...prev, { path: clean, name: name.trim(), key: rootKey({ path: clean, name }) }]);
  };

  const removeRoot = (path: string) => {
    if (draft.length <= 1) {
      setRootsError('至少需要保留一个音乐目录');
      return;
    }
    dirtyRef.current = true;
    setRootsError('');
    setDraft((prev) => prev.filter((d) => d.path !== path));
  };

  const renameRoot = (path: string, name: string) => {
    dirtyRef.current = true;
    setDraft((prev) => prev.map((d) => (d.path === path ? { ...d, name } : d)));
  };

  const rootsDirty = useMemo(() => {
    if (!settings) return false;
    const a = draft.map((d) => `${d.path}\u0000${(d.name || '').trim()}`).join('\n');
    const b = settings.roots.map((r) => `${r.path}\u0000${r.name === '音乐库' && settings.roots.length === 1 ? '' : r.name}`).join('\n');
    return a !== b;
  }, [draft, settings]);

  const saveRoots = async (andScan: boolean) => {
    if (savingRoots) return;
    setRootsError('');
    setSavingRoots(true);
    try {
      const payload: RootSetting[] = draft.map((d) => ({ path: d.path, name: d.name?.trim() || undefined }));
      const res = await api<LibrarySettings>('/settings/library', { method: 'PUT', body: { roots: payload } });
      dirtyRef.current = false;
      applySettings(res);
      if (andScan) {
        try {
          await api('/scan', { method: 'POST', body: {} });
          success('音乐库位置已保存，正在重新扫描');
          window.setTimeout(() => void load(true), 600);
        } catch (e) {
          toastError(e instanceof Error ? e.message : '启动扫描失败');
        }
      } else {
        success('音乐库位置已保存，重新扫描后生效');
      }
    } catch (e) {
      setRootsError(e instanceof Error ? e.message : '保存失败');
    } finally {
      setSavingRoots(false);
    }
  };

  const startScan = async () => {
    if (scanBusy) return;
    setScanBusy(true);
    try {
      await api('/scan', { method: 'POST', body: {} });
      window.setTimeout(() => void load(true), 500);
    } catch (e) {
      toastError(e instanceof Error ? e.message : '启动扫描失败');
    } finally {
      setScanBusy(false);
    }
  };

  const saveCache = async (enabled = hotEnabled, limit = hotLimit) => {
    if (savingCache) return;
    setCacheError('');
    setSavingCache(true);
    try {
      const res = await api<CacheStatus>('/settings/cache', { method: 'PUT', body: { enabled, limit_mb: limit } });
      setCache(res);
      setHotEnabled(res.enabled);
      success(enabled ? '固态热缓存设置已保存' : '固态热缓存已关闭并清空');
    } catch (e) {
      setCacheError(e instanceof Error ? e.message : '保存失败');
    } finally {
      setSavingCache(false);
    }
  };

  const prefetch = async (scope: 'favorites' | 'recent' | 'all') => {
    if (prefetchBusy) return;
    setCacheError('');
    setPrefetchBusy(scope);
    try {
      const res = await api<{ queued: number; total: number }>('/cache/prefetch', { method: 'POST', body: { scope } });
      if (res.queued === 0) {
        toastError('没有需要预取的歌曲');
      } else {
        success(`已加入预取队列：${res.queued} 首`);
      }
      window.setTimeout(() => void load(true), 400);
    } catch (e) {
      setCacheError(e instanceof Error ? e.message : '预取失败');
    } finally {
      setPrefetchBusy(null);
    }
  };

  if (!isAdmin) {
    return (
      <div className="page">
        <EmptyState icon={<Lock size={28} />} title="仅管理员可访问" description="音乐库位置与固态缓存属于服务器设置，请使用管理员账号登录。" />
      </div>
    );
  }

  if (loading && !settings) {
    return (
      <div className="page">
        <div className="skeleton skeleton--title" />
        <div className="list-skeleton">{[0, 1, 2].map((i) => <div key={i} className="skeleton skeleton--row" />)}</div>
      </div>
    );
  }

  if (fatal || !settings || !cache) {
    return (
      <div className="page">
        <EmptyState icon={<AlertCircle size={28} />} title="无法加载设置" description={fatal || '请稍后重试'} action={<button type="button" className="btn btn--primary" onClick={() => void load()}>重试</button>} />
      </div>
    );
  }

  const scan = settings.scan;
  const scanPercent = scan.total > 0 ? Math.min(100, Math.round((scan.processed / scan.total) * 100)) : 0;
  const hotUsedPct = cache.limit_bytes > 0 ? Math.min(100, Math.round((cache.used_bytes / cache.limit_bytes) * 100)) : 0;
  const extraCandidates = settings.candidates.filter((c) => !draft.some((d) => d.path === c.path));

  return (
    <div className="page settings-page">
      <header className="page-head">
        <div>
          <div className="eyebrow">管理员</div>
          <h1 className="page-title">设置</h1>
          <p className="page-subtitle">设置音乐库位置与固态盘缓存策略，让机械盘尽量保持休眠。</p>
        </div>
        <div className="page-head__actions">
          <button type="button" className="btn btn--secondary" onClick={() => void load()} disabled={loading}>
            <RefreshCw size={16} className={loading ? 'spin' : ''} /> 刷新
          </button>
          <button type="button" className="btn btn--primary" onClick={() => void startScan()} disabled={scan.running || scanBusy}>
            {scan.running ? <LoaderCircle size={16} className="spin" /> : <Database size={16} />} {scan.running ? '正在扫描…' : '扫描音乐库'}
          </button>
        </div>
      </header>

      {settings.needs_rescan && !scan.running && (
        <div className="settings-banner settings-banner--warn" role="status">
          <AlertCircle size={18} />
          <div>
            <strong>音乐库位置已修改</strong>
            <span>当前歌曲仍来自上一次扫描。点击「扫描音乐库」后，新的目录结构与封面才会生效。</span>
          </div>
          <button type="button" className="btn btn--primary btn--sm" onClick={() => void startScan()} disabled={scanBusy}>立即扫描</button>
        </div>
      )}

      {/* ---------------- 音乐库位置 ---------------- */}
      <section className="settings-card">
        <div className="settings-card__head">
          <div className="settings-card__title">
            <span className="settings-card__icon"><HardDrive size={20} /></span>
            <div>
              <h2>音乐库位置</h2>
              <p>选择容器内已挂载的音乐目录，可以同时使用多个目录（最多 8 个）。</p>
            </div>
          </div>
          {draft.length > 1 && <span className="chip chip--accent">{draft.length} 个目录</span>}
        </div>

        <div className="root-list">
          {draft.map((r, idx) => {
            const info = settings.roots.find((x) => x.path === r.path);
            const exists = info ? info.exists : true;
            return (
              <div key={r.key} className={`root-item ${exists ? '' : 'is-missing'}`}>
                <span className="root-item__index">{idx + 1}</span>
                <div className="root-item__main">
                  <div className="root-item__path mono">{r.path}</div>
                  <div className="root-item__meta">
                    {info ? (
                      <>
                        <span className={`chip ${info.mounted ? 'chip--ok' : ''}`}>{info.mounted ? '已挂载' : '未挂载'}</span>
                        <span className="chip">{info.tracks} 首歌曲</span>
                        {!info.exists && <span className="chip chip--danger">目录不存在</span>}
                      </>
                    ) : (
                      <span className="chip chip--accent">待保存</span>
                    )}
                  </div>
                </div>
                <label className="root-item__name">
                  <span className="sr-only">显示名称</span>
                  <input
                    type="text"
                    value={r.name || ''}
                    maxLength={40}
                    placeholder={r.path.split('/').filter(Boolean).pop() || '目录名称'}
                    onChange={(e) => renameRoot(r.path, e.target.value)}
                    disabled={draft.length === 1}
                    title={draft.length === 1 ? '只有一个目录时直接显示其中的文件夹；添加第二个目录后，这里会作为顶层文件夹名' : '多目录时作为顶层文件夹名'}
                  />
                </label>
                <button type="button" className="icon-btn icon-btn--sm" onClick={() => removeRoot(r.path)} disabled={draft.length <= 1} aria-label={`移除 ${r.path}`} title={draft.length <= 1 ? '至少保留一个目录' : '移除'}>
                  <Trash2 size={16} />
                </button>
              </div>
            );
          })}
        </div>
        {draft.length === 1 && <p className="settings-hint">只有一个目录时，目录里的文件夹会直接显示在「文件夹」页顶层。添加第二个目录后，每个目录会成为一个顶层文件夹，名称可在右侧修改。</p>}

        <div className="settings-sub">
          <div className="settings-sub__title"><FolderPlus size={15} /> 添加到音乐库</div>
          {extraCandidates.length > 0 ? (
            <div className="candidate-list">
              {extraCandidates.map((c) => (
                <button key={c.path} type="button" className="candidate-item" onClick={() => addRoot(c.path)}>
                  <span className="candidate-item__plus"><Plus size={15} /></span>
                  <span className="candidate-item__path mono">{c.path}</span>
                  <span className="candidate-item__tags">
                    {c.mounted ? <span className="chip chip--ok">已挂载</span> : <span className="chip">容器内目录</span>}
                    <span className="chip">选择</span>
                  </span>
                </button>
              ))}
            </div>
          ) : (
            <p className="settings-hint">没有检测到其他已挂载目录。把新的音乐目录挂载到容器后（见下方说明），刷新本页即可看到。</p>
          )}

          <div className="custom-root">
            <div className="field">
              <div className="field__control">
                <input
                  type="text"
                  value={customPath}
                  onChange={(e) => setCustomPath(e.target.value)}
                  placeholder="手动输入容器内路径，例如 /music2 或 /音乐/无损"
                  spellCheck={false}
                  autoCapitalize="off"
                  autoCorrect="off"
                />
              </div>
            </div>
            <div className="field custom-root__name">
              <div className="field__control">
                <input type="text" value={customName} onChange={(e) => setCustomName(e.target.value)} placeholder="显示名称（可选）" maxLength={40} />
              </div>
            </div>
            <button
              type="button"
              className="btn btn--secondary"
              onClick={() => {
                addRoot(customPath, customName);
                if (customPath.trim().startsWith('/')) {
                  setCustomPath('');
                  setCustomName('');
                }
              }}
              disabled={!customPath.trim()}
            >
              <Plus size={16} /> 添加
            </button>
          </div>
        </div>

        {rootsError && <div className="inline-error" role="alert">{rootsError}</div>}

        <div className="settings-actions">
          <p className="form-note">
            <AlertCircle size={15} />
            <span>容器只能看到已挂载的目录。新增目录时，请先在 <code>docker-compose.yml</code> 的 <code>volumes</code> 里追加一行，例如 <code>/vol1/1000/音乐2:/music2:ro</code>，再重新创建容器。</span>
          </p>
          <div className="settings-actions__buttons">
            <button type="button" className="btn btn--secondary" onClick={() => void saveRoots(false)} disabled={!rootsDirty || savingRoots || scan.running}>
              {savingRoots && <LoaderCircle size={16} className="spin" />} 仅保存
            </button>
            <button type="button" className="btn btn--primary" onClick={() => void saveRoots(true)} disabled={(!rootsDirty && !settings.needs_rescan) || savingRoots || scan.running}>
              {savingRoots ? <LoaderCircle size={16} className="spin" /> : <Check size={16} />} 保存并扫描
            </button>
          </div>
        </div>

        <div className="scan-box">
          {scan.running ? (
            <>
              <div className="scan-box__row">
                <span><LoaderCircle size={15} className="spin" /> 正在扫描 · {scan.phase === 'walking' ? '遍历目录' : scan.phase === 'probing' ? '读取标签与封面' : '整理音乐库'}</span>
                <strong className="tabular">{scan.processed} / {scan.total}</strong>
              </div>
              <div className="scan-box__bar"><span style={{ width: `${scanPercent}%` }} /></div>
            </>
          ) : scan.phase === 'error' ? (
            <div className="scan-box__row scan-box__row--error"><AlertCircle size={15} /><span>上次扫描失败：{scan.last_error || '未知错误'}</span></div>
          ) : (
            <div className="scan-box__row">
              <span>{scan.last_scan_at > 0 ? `上次扫描：${new Date(scan.last_scan_at * 1000).toLocaleString('zh-CN')}` : '尚未完成过扫描'}</span>
              <span className="tabular">{scan.total > 0 ? `共 ${scan.total} 首 · 新增 ${scan.added} · 更新 ${scan.updated} · 移除 ${scan.removed}${scan.failed ? ` · 失败 ${scan.failed}` : ''}` : ''}</span>
            </div>
          )}
        </div>
      </section>

      {/* ---------------- 固态热缓存 ---------------- */}
      <section className="settings-card">
        <div className="settings-card__head">
          <div className="settings-card__title">
            <span className="settings-card__icon"><Zap size={20} /></span>
            <div>
              <h2>固态热缓存与预取</h2>
              <p>播放过的歌曲会自动复制或转码到 NAS 的固态盘；再次播放直接读固态，不再唤醒机械盘。</p>
            </div>
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={hotEnabled}
            aria-label="固态热缓存开关"
            className={`switch ${hotEnabled ? 'is-on' : ''}`}
            onClick={() => {
              const next = !hotEnabled;
              setHotEnabled(next);
              void saveCache(next, hotLimit);
            }}
            disabled={savingCache}
          >
            <span className="switch__thumb" />
          </button>
        </div>

        <div className="cache-stats">
          <div className="cache-stat">
            <span>热缓存已用</span>
            <strong className="tabular">{formatBytes(cache.used_bytes)}</strong>
            <small>{cache.files} 首 · 上限 {formatBytes(cache.limit_bytes)}</small>
          </div>
          <div className="cache-stat">
            <span>转码缓存已用</span>
            <strong className="tabular">{formatBytes(cache.transcode_used_bytes)}</strong>
            <small>{cache.transcode_files} 个转码文件（同样在固态盘）</small>
          </div>
          <div className="cache-stat">
            <span>预取进度</span>
            <strong className="tabular">{cache.prefetch.done + cache.prefetch.failed} / {cache.prefetch.total}</strong>
            <small>{cache.prefetch.running ? `进行中 · 排队 ${cache.prefetch.queued}` : '空闲'}{cache.prefetch.failed ? ` · 失败 ${cache.prefetch.failed}` : ''}</small>
          </div>
        </div>

        <div className="cache-meter" aria-hidden="true">
          <span style={{ width: `${hotUsedPct}%` }} />
        </div>

        <div className="cache-form">
          <div className="field cache-form__limit">
            <span className="field__label">热缓存容量上限 <em>{hotLimit} MB</em></span>
            <div className="field__control">
              <input
                type="range"
                min={64}
                max={16384}
                step={64}
                value={Math.min(16384, Math.max(64, hotLimit))}
                onChange={(e) => setHotLimit(Number(e.target.value))}
                disabled={!hotEnabled}
                aria-label="热缓存容量上限（MB）"
              />
            </div>
            <div className="chip-row">
              {HOT_PRESETS.map((mb) => (
                <button key={mb} type="button" className={`chip chip--btn ${hotLimit === mb ? 'chip--accent' : ''}`} onClick={() => setHotLimit(mb)} disabled={!hotEnabled}>
                  {mb >= 1024 ? `${mb / 1024} GB` : `${mb} MB`}
                </button>
              ))}
            </div>
          </div>
          <div className="cache-form__actions">
            <button type="button" className="btn btn--secondary" onClick={() => void saveCache(hotEnabled, hotLimit)} disabled={savingCache || (hotLimit === Math.round(cache.limit_bytes / (1024 * 1024)) && hotEnabled === cache.enabled)}>
              {savingCache ? <LoaderCircle size={16} className="spin" /> : <Check size={16} />} 保存容量
            </button>
          </div>
        </div>

        {cacheError && <div className="inline-error" role="alert">{cacheError}</div>}

        <div className="settings-sub">
          <div className="settings-sub__title"><Zap size={15} /> 预取到固态盘</div>
          <p className="settings-hint">把常听的歌提前放到固态盘，之后点播就不必等机械盘唤醒。转码格式（ALAC、WMA、AIFF 等）会直接转好并缓存。</p>
          <div className="prefetch-actions">
            <button type="button" className="btn btn--secondary" onClick={() => void prefetch('favorites')} disabled={!cache.enabled || prefetching || prefetchBusy !== null}>
              {prefetchBusy === 'favorites' ? <LoaderCircle size={16} className="spin" /> : <Zap size={16} />} 预取我的收藏
            </button>
            <button type="button" className="btn btn--secondary" onClick={() => void prefetch('recent')} disabled={!cache.enabled || prefetching || prefetchBusy !== null}>
              {prefetchBusy === 'recent' ? <LoaderCircle size={16} className="spin" /> : <Zap size={16} />} 预取最近播放
            </button>
            <button type="button" className="btn btn--secondary" onClick={() => void prefetch('all')} disabled={!cache.enabled || prefetching || prefetchBusy !== null}>
              {prefetchBusy === 'all' ? <LoaderCircle size={16} className="spin" /> : <Zap size={16} />} 预取整个音乐库
            </button>
          </div>
          {!cache.enabled && <p className="settings-hint settings-hint--warn">热缓存已关闭，开启后才能预取。</p>}
        </div>
      </section>

      {/* ---------------- 安全连接 ---------------- */}
      <section className="settings-card">
        <div className="settings-card__head">
          <div className="settings-card__title">
            <span className="settings-card__icon"><ShieldCheck size={20} /></span>
            <div>
              <h2>加密连接</h2>
              <p>服务器内置 HTTPS（自签证书）。手机 App 首次连接时会固定下方证书指纹，之后每次请求都校验，防止局域网中间人攻击。</p>
            </div>
          </div>
        </div>
        <div className="info-grid settings-info">
          <div className="info-row">
            <span>HTTPS 端口</span>
            <strong className="mono">{health?.tls_port ? `${health.tls_port}（映射到宿主机的同一端口）` : '未启用'}</strong>
          </div>
          <div className="info-row">
            <span>证书指纹 SHA-256</span>
            <strong className="mono settings-fingerprint">{health?.tls_fingerprint || '—'}</strong>
          </div>
        </div>
        <p className="form-note">
          <Lock size={15} />
          <span>网页版仍通过 HTTP 端口访问（局域网内使用）；手机 App 只允许通过 HTTPS 连接，密码与音频流全部走加密通道。</span>
        </p>
      </section>
    </div>
  );
}
