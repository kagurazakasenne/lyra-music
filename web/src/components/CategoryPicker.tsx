import { useEffect, useState, type FormEvent } from 'react';
import { Check, FolderOpen, Inbox, LoaderCircle, Plus } from 'lucide-react';
import type { FavoriteCategory, FavoriteKind } from '../types';
import { DEFAULT_CATEGORY_ID, DEFAULT_CATEGORY_NAME, useFavorites } from '../context/FavoritesContext';
import { useToast } from '../context/ToastContext';
import { Modal } from './Modal';

const KIND_LABEL: Record<FavoriteKind, string> = {
  track: '歌曲',
  album: '专辑',
  folder: '文件夹',
};

/** Splits the server list into the built-in default category and the user-created ones. */
export function splitCategories(categories: FavoriteCategory[]): { def: FavoriteCategory | null; custom: FavoriteCategory[] } {
  const def = categories.find((c) => c.is_default || c.id === DEFAULT_CATEGORY_ID) ?? null;
  return { def, custom: categories.filter((c) => c !== def) };
}

export function defaultCategoryName(categories: FavoriteCategory[]): string {
  return splitCategories(categories).def?.name || DEFAULT_CATEGORY_NAME;
}

/** Display name for an item's category id; null maps to the built-in default category. */
export function categoryDisplayName(categories: FavoriteCategory[], categoryId?: number | null): string {
  const id = categoryId ?? DEFAULT_CATEGORY_ID;
  return categories.find((c) => c.id === id)?.name || DEFAULT_CATEGORY_NAME;
}

interface CategoryPickerProps {
  open: boolean;
  onClose: () => void;
  kind: FavoriteKind;
  refId: number | null;
  refTitle?: string;
  currentCategoryId: number | null;
  onDone?: () => void;
}

/** "移动到分类…" dialog for an item that is already in the favorites. */
export function CategoryPicker({ open, onClose, kind, refId, refTitle, currentCategoryId, onDone }: CategoryPickerProps) {
  const { categories, assignCategory, createCategory } = useFavorites();
  const { success } = useToast();
  const [busy, setBusy] = useState<string | null>(null);
  const [newName, setNewName] = useState('');
  const [error, setError] = useState('');
  const { def, custom } = splitCategories(categories);
  const defName = def?.name || DEFAULT_CATEGORY_NAME;

  useEffect(() => {
    if (open) {
      setBusy(null);
      setNewName('');
      setError('');
    }
  }, [open]);

  const choose = async (categoryId: number | null, label: string) => {
    if (refId == null || busy) return;
    if (categoryId === currentCategoryId) {
      onClose();
      return;
    }
    setBusy(categoryId == null ? 'default' : String(categoryId));
    setError('');
    try {
      await assignCategory(kind, refId, categoryId);
      success(`已移入「${label}」`);
      onDone?.();
      onClose();
    } catch (e) {
      setError(e instanceof Error ? e.message : '分类失败');
    } finally {
      setBusy(null);
    }
  };

  const submitNew = async (e: FormEvent) => {
    e.preventDefault();
    if (refId == null || busy) return;
    const name = newName.trim();
    if (!name) {
      setError('分类名称不能为空');
      return;
    }
    setBusy('new');
    setError('');
    try {
      const cat = await createCategory(name);
      await assignCategory(kind, refId, cat.id);
      success(`已新建分类「${cat.name}」并归入`);
      setNewName('');
      onDone?.();
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : '新建分类失败');
    } finally {
      setBusy(null);
    }
  };

  return (
    <Modal
      open={open}
      onClose={onClose}
      title="移动到分类"
      description={refTitle ? `把${KIND_LABEL[kind]}「${refTitle}」移到哪个收藏夹。` : '选择一个收藏夹。'}
      size="sm"
    >
      <div className="cat-picker">
        <div className="cat-picker__list" role="listbox" aria-label="收藏分类">
          <button
            type="button"
            role="option"
            aria-selected={currentCategoryId === null}
            data-cat="default"
            className={`cat-option cat-option--default ${currentCategoryId === null ? 'is-active' : ''}`}
            disabled={busy !== null}
            onClick={() => void choose(null, defName)}
          >
            <span className="cat-option__icon cat-option__icon--default"><Inbox size={16} /></span>
            <span className="cat-option__text">
              <strong>{defName}</strong>
              <span>{def?.item_count ?? 0} 项收藏 · 没选分类的都放这里</span>
            </span>
            {busy === 'default' ? <LoaderCircle size={16} className="spin" /> : currentCategoryId === null && <Check size={16} className="cat-option__check" />}
          </button>
          {custom.map((c) => {
            const active = currentCategoryId === c.id;
            return (
              <button
                key={c.id}
                type="button"
                role="option"
                aria-selected={active}
                data-cat={c.id}
                className={`cat-option ${active ? 'is-active' : ''}`}
                disabled={busy !== null}
                onClick={() => void choose(c.id, c.name)}
              >
                <span className="cat-option__icon cat-option__icon--cat"><FolderOpen size={16} /></span>
                <span className="cat-option__text">
                  <strong>{c.name}</strong>
                  <span>{c.item_count} 项收藏</span>
                </span>
                {busy === String(c.id) ? <LoaderCircle size={16} className="spin" /> : active && <Check size={16} className="cat-option__check" />}
              </button>
            );
          })}
        </div>
        {custom.length === 0 && (
          <p className="cat-picker__empty">还没有自建分类，在下面新建一个吧。</p>
        )}
        <form className="cat-picker__new" onSubmit={submitNew}>
          <div className="field__control">
            <input
              type="text"
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              maxLength={24}
              placeholder="新建分类，例如：深夜循环"
              aria-label="新建分类名称"
              data-autofocus
            />
          </div>
          <button type="submit" className="btn btn--primary btn--sm" disabled={busy !== null || !newName.trim()}>
            {busy === 'new' ? <LoaderCircle size={15} className="spin" /> : <Plus size={15} />}
            新建并归入
          </button>
        </form>
        {error && <div className="inline-error" role="alert">{error}</div>}
      </div>
    </Modal>
  );
}

/**
 * Global dialog shown whenever the user hearts / favorites something new:
 * pick a category (or accept the default one) and the item is favorited into
 * it in a single request, so nothing lands in the wrong place to tidy up later.
 */
export function FavoritePickerHost() {
  const { pendingFavorite, categories, completeFavorite, dismissFavoritePicker, createCategory } = useFavorites();
  const { success } = useToast();
  const [busy, setBusy] = useState<string | null>(null);
  const [newName, setNewName] = useState('');
  const [error, setError] = useState('');
  const { def, custom } = splitCategories(categories);
  const defName = def?.name || DEFAULT_CATEGORY_NAME;
  const open = !!pendingFavorite;
  const kind = pendingFavorite?.kind;
  const refId = pendingFavorite?.refId;

  useEffect(() => {
    if (open) {
      setBusy(null);
      setNewName('');
      setError('');
    }
  }, [open, kind, refId]);

  const pick = async (categoryId: number | null, key: string) => {
    if (!pendingFavorite || busy) return;
    setBusy(key);
    setError('');
    try {
      await completeFavorite(categoryId);
    } catch (e) {
      setError(e instanceof Error ? e.message : '收藏失败');
      setBusy(null);
    }
  };

  const submitNew = async (e: FormEvent) => {
    e.preventDefault();
    if (!pendingFavorite || busy) return;
    const name = newName.trim();
    if (!name) {
      setError('分类名称不能为空');
      return;
    }
    setBusy('new');
    setError('');
    try {
      const cat = await createCategory(name);
      await completeFavorite(cat.id, cat.name);
    } catch (err) {
      setError(err instanceof Error ? err.message : '新建分类失败');
      setBusy(null);
    }
  };

  return (
    <Modal
      open={open}
      onClose={() => { if (!busy) dismissFavoritePicker(); }}
      title="收藏到分类"
      description={pendingFavorite ? `把${KIND_LABEL[pendingFavorite.kind]}「${pendingFavorite.title}」放进哪个收藏夹？不选的话就放进「${defName}」。` : undefined}
      size="sm"
    >
      <div className="cat-picker fav-pick">
        <div className="cat-picker__list" role="listbox" aria-label="选择收藏夹">
          <button
            type="button"
            role="option"
            aria-selected={false}
            data-cat="default"
            data-autofocus
            className="cat-option cat-option--default fav-pick__row"
            disabled={busy !== null}
            onClick={() => void pick(null, 'default')}
          >
            <span className="cat-option__icon cat-option__icon--default"><Inbox size={16} /></span>
            <span className="cat-option__text">
              <strong>{defName}</strong>
              <span>{def?.item_count ?? 0} 项收藏 · 不选分类就放这里</span>
            </span>
            {busy === 'default' ? <LoaderCircle size={16} className="spin" /> : <span className="fav-pick__go">收藏</span>}
          </button>
          {custom.map((c) => (
            <button
              key={c.id}
              type="button"
              role="option"
              aria-selected={false}
              data-cat={c.id}
              className="cat-option fav-pick__row"
              disabled={busy !== null}
              onClick={() => void pick(c.id, String(c.id))}
            >
              <span className="cat-option__icon cat-option__icon--cat"><FolderOpen size={16} /></span>
              <span className="cat-option__text">
                <strong>{c.name}</strong>
                <span>{c.item_count} 项收藏</span>
              </span>
              {busy === String(c.id) ? <LoaderCircle size={16} className="spin" /> : <span className="fav-pick__go">收藏</span>}
            </button>
          ))}
        </div>
        <form className="cat-picker__new" onSubmit={submitNew}>
          <div className="field__control">
            <input
              type="text"
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              maxLength={24}
              placeholder="新建分类并直接收藏，例如：深夜循环"
              aria-label="新建分类名称"
            />
          </div>
          <button type="submit" className="btn btn--primary btn--sm" disabled={busy !== null || !newName.trim()}>
            {busy === 'new' ? <LoaderCircle size={15} className="spin" /> : <Plus size={15} />}
            新建并收藏
          </button>
        </form>
        {error && <div className="inline-error" role="alert">{error}</div>}
        <div className="cat-picker__foot">
          <button type="button" className="btn btn--ghost btn--sm" onClick={dismissFavoritePicker} disabled={busy !== null}>
            取消
          </button>
          <button type="button" className="btn btn--primary btn--sm fav-pick__default" onClick={() => void pick(null, 'default')} disabled={busy !== null}>
            {busy === 'default' ? <LoaderCircle size={15} className="spin" /> : <Inbox size={15} />}
            收藏到{defName}
          </button>
        </div>
      </div>
    </Modal>
  );
}
