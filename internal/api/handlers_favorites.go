package api

import (
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"unicode/utf8"

	"lyra/internal/model"
	"lyra/internal/store"
)

const maxCategoryNameRunes = 24

func normalizeCategoryName(raw string) (string, error) {
	name := strings.Join(strings.Fields(raw), " ")
	if name == "" {
		return "", errors.New("分类名称不能为空")
	}
	if utf8.RuneCountInString(name) > maxCategoryNameRunes {
		return "", errors.New("分类名称最多 24 个字符")
	}
	return name, nil
}

// decodeOptionalCategoryID reads an optional {"category_id": N} body used by the
// favorite endpoints so a single PUT can favorite and file an item at once.
// An empty body, null or 0 all mean the built-in default category (nil).
func decodeOptionalCategoryID(w http.ResponseWriter, r *http.Request) (*int64, error) {
	if r.Body == nil {
		return nil, nil
	}
	raw, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 1<<16))
	if err != nil {
		return nil, errors.New("请求内容格式不正确")
	}
	if len(bytes.TrimSpace(raw)) == 0 {
		return nil, nil
	}
	var in struct {
		CategoryID *int64 `json:"category_id"`
	}
	if err := json.Unmarshal(raw, &in); err != nil {
		return nil, errors.New("请求内容格式不正确")
	}
	if in.CategoryID != nil {
		if *in.CategoryID < 0 {
			return nil, errors.New("分类不存在")
		}
		if *in.CategoryID == store.DefaultCategoryID {
			return nil, nil
		}
	}
	return in.CategoryID, nil
}

func (s *Server) handleFavoriteCategories(w http.ResponseWriter, r *http.Request, u model.User) {
	cats, err := s.db.ListFavoriteCategories(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取收藏分类")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"categories": cats})
}

func (s *Server) handleCreateFavoriteCategory(w http.ResponseWriter, r *http.Request, u model.User) {
	var in struct {
		Name string `json:"name"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	name, err := normalizeCategoryName(in.Name)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	cat, err := s.db.CreateFavoriteCategory(r.Context(), u.ID, name)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrCategoryExists):
			writeError(w, http.StatusConflict, "已存在同名分类")
		case errors.Is(err, store.ErrCategoryLimit):
			writeError(w, http.StatusBadRequest, "收藏分类数量已达上限")
		default:
			slog.Error("create favorite category", "error", err)
			writeError(w, http.StatusInternalServerError, "创建分类失败")
		}
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"category": cat})
}

func (s *Server) handleRenameFavoriteCategory(w http.ResponseWriter, r *http.Request, u model.User) {
	if r.PathValue("id") == "0" {
		writeError(w, http.StatusBadRequest, "默认收藏夹不能重命名")
		return
	}
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的分类")
		return
	}
	var in struct {
		Name string `json:"name"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	name, err := normalizeCategoryName(in.Name)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	cat, err := s.db.RenameFavoriteCategory(r.Context(), u.ID, id, name)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "分类不存在")
		case errors.Is(err, store.ErrCategoryExists):
			writeError(w, http.StatusConflict, "已存在同名分类")
		default:
			slog.Error("rename favorite category", "error", err)
			writeError(w, http.StatusInternalServerError, "重命名分类失败")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"category": cat})
}

func (s *Server) handleDeleteFavoriteCategory(w http.ResponseWriter, r *http.Request, u model.User) {
	if r.PathValue("id") == "0" {
		writeError(w, http.StatusBadRequest, "默认收藏夹不能删除")
		return
	}
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的分类")
		return
	}
	if err := s.db.DeleteFavoriteCategory(r.Context(), u.ID, id); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "分类不存在")
			return
		}
		slog.Error("delete favorite category", "error", err)
		writeError(w, http.StatusInternalServerError, "删除分类失败")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleSetFavoriteCategory(w http.ResponseWriter, r *http.Request, u model.User) {
	kind := r.PathValue("kind")
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的收藏内容")
		return
	}
	var in struct {
		CategoryID *int64 `json:"category_id"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.db.SetFavoriteCategory(r.Context(), u.ID, kind, id, in.CategoryID); err != nil {
		switch {
		case errors.Is(err, store.ErrInvalidKind):
			writeError(w, http.StatusBadRequest, "不支持的收藏类型")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "分类或收藏内容不存在")
		case errors.Is(err, store.ErrNotFavorited):
			writeError(w, http.StatusNotFound, "尚未收藏，无法分类")
		default:
			slog.Error("set favorite category", "error", err)
			writeError(w, http.StatusInternalServerError, "分类失败")
		}
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleAddAlbumFavorite(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的专辑")
		return
	}
	catID, err := decodeOptionalCategoryID(w, r)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.db.AddAlbumFavorite(r.Context(), u.ID, id, catID); err != nil {
		switch {
		case errors.Is(err, store.ErrCategoryNotFound):
			writeError(w, http.StatusNotFound, "分类不存在")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "专辑不存在")
		default:
			writeError(w, http.StatusInternalServerError, "收藏失败")
		}
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleRemoveAlbumFavorite(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的专辑")
		return
	}
	if err := s.db.RemoveAlbumFavorite(r.Context(), u.ID, id); err != nil {
		writeError(w, http.StatusInternalServerError, "取消收藏失败")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleAddFolderFavorite(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的文件夹")
		return
	}
	f, err := s.db.GetFolder(r.Context(), id)
	if err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "文件夹不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "收藏失败")
		return
	}
	if f.Path == "" {
		writeError(w, http.StatusBadRequest, "不能收藏音乐库根目录")
		return
	}
	catID, err := decodeOptionalCategoryID(w, r)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.db.AddFolderFavorite(r.Context(), u.ID, id, catID); err != nil {
		switch {
		case errors.Is(err, store.ErrCategoryNotFound):
			writeError(w, http.StatusNotFound, "分类不存在")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "文件夹不存在")
		default:
			writeError(w, http.StatusInternalServerError, "收藏失败")
		}
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleRemoveFolderFavorite(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的文件夹")
		return
	}
	if err := s.db.RemoveFolderFavorite(r.Context(), u.ID, id); err != nil {
		writeError(w, http.StatusInternalServerError, "取消收藏失败")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
