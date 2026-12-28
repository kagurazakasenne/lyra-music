package api

import (
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"path/filepath"

	"lyra/internal/library"
	"lyra/internal/model"
)

func (s *Server) librarySettings(r *http.Request) (model.LibrarySettings, error) {
	ctx := r.Context()
	roots := library.LoadRoots(ctx, s.db, s.cfg.MusicDir)
	mounted := library.MountedPaths()
	out := model.LibrarySettings{
		Roots:       make([]model.LibraryRoot, 0, roots.Len()),
		Multi:       roots.Multi(),
		NeedsRescan: library.NeedsRescan(ctx, s.db),
		Scan:        s.scanner.Status(),
	}
	for _, root := range roots.List() {
		clean := filepath.Clean(root.Path)
		lr := model.LibraryRoot{Path: root.Path, Name: root.Name, Prefix: root.Prefix, Mounted: mounted[clean]}
		if st, err := os.Stat(clean); err == nil && st.IsDir() {
			lr.Exists, lr.IsDir = true, true
		}
		if n, err := s.db.CountTracksByPathPrefix(ctx, root.Prefix); err == nil {
			lr.Tracks = n
		}
		out.Roots = append(out.Roots, lr)
	}
	out.Candidates = library.DetectRootCandidates(s.cfg.MusicDir, s.cfg.DataDir, roots)
	return out, nil
}

func (s *Server) handleGetLibrarySettings(w http.ResponseWriter, r *http.Request, _ model.User) {
	settings, err := s.librarySettings(r)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取音乐库设置")
		return
	}
	writeJSON(w, http.StatusOK, settings)
}

func (s *Server) handlePutLibrarySettings(w http.ResponseWriter, r *http.Request, _ model.User) {
	var in struct {
		Roots []library.RootSetting `json:"roots"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if s.scanner.Status().Running {
		writeError(w, http.StatusConflict, "正在扫描音乐库，请等待扫描完成后再修改位置")
		return
	}
	ctx := r.Context()
	cleaned, err := library.NormalizeRootSettings(in.Roots, s.cfg.DataDir)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	for _, rs := range cleaned {
		st, err := os.Stat(rs.Path)
		if err != nil {
			writeError(w, http.StatusBadRequest, fmt.Sprintf("目录不存在或没有挂载到容器：%s", rs.Path))
			return
		}
		if !st.IsDir() {
			writeError(w, http.StatusBadRequest, fmt.Sprintf("路径不是目录：%s", rs.Path))
			return
		}
	}
	if _, err := library.SaveRootSettings(ctx, s.db, cleaned, s.cfg.MusicDir, s.cfg.DataDir); err != nil {
		slog.Error("save library roots", "error", err)
		writeError(w, http.StatusInternalServerError, "保存音乐库位置失败")
		return
	}
	if err := library.MarkRootsUpdated(ctx, s.db); err != nil {
		slog.Error("mark roots updated", "error", err)
		writeError(w, http.StatusInternalServerError, "保存音乐库位置失败")
		return
	}
	settings, err := s.librarySettings(r)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取音乐库设置")
		return
	}
	writeJSON(w, http.StatusOK, settings)
}

func (s *Server) handleCacheStatus(w http.ResponseWriter, r *http.Request, _ model.User) {
	writeJSON(w, http.StatusOK, s.streamer.CacheStatus(r.Context()))
}

func (s *Server) handlePutCacheSettings(w http.ResponseWriter, r *http.Request, _ model.User) {
	var in struct {
		Enabled *bool `json:"enabled"`
		LimitMB int64 `json:"limit_mb"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	ctx := r.Context()
	cur := s.streamer.CacheStatus(ctx)
	enabled := cur.Enabled
	if in.Enabled != nil {
		enabled = *in.Enabled
	}
	limitMB := in.LimitMB
	if limitMB <= 0 {
		limitMB = cur.LimitBytes / (1024 * 1024)
	}
	if err := s.streamer.SetHotSettings(ctx, enabled, limitMB); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, s.streamer.CacheStatus(ctx))
}

func (s *Server) handlePrefetch(w http.ResponseWriter, r *http.Request, u model.User) {
	var in struct {
		Scope    string  `json:"scope"`
		TrackIDs []int64 `json:"track_ids"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	ctx := r.Context()
	if !s.streamer.HotEnabled(ctx) {
		writeError(w, http.StatusConflict, "固态热缓存已关闭，请先在设置中开启")
		return
	}
	var (
		files []model.TrackFile
		err   error
	)
	switch in.Scope {
	case "favorites":
		files, err = s.db.TrackFilesFavorites(ctx, u.ID)
	case "recent":
		files, err = s.db.TrackFilesRecent(ctx, u.ID, 200)
	case "all":
		if u.Role != "admin" {
			writeError(w, http.StatusForbidden, "只有管理员可以预取整个音乐库")
			return
		}
		files, err = s.db.TrackFilesAll(ctx)
	case "":
		if len(in.TrackIDs) == 0 {
			writeError(w, http.StatusBadRequest, "请指定要预取的歌曲")
			return
		}
		files, err = s.db.TrackFilesByIDs(ctx, in.TrackIDs)
	default:
		writeError(w, http.StatusBadRequest, "不支持的预取范围")
		return
	}
	if err != nil && !errors.Is(err, os.ErrNotExist) {
		slog.Error("prefetch query", "error", err)
		writeError(w, http.StatusInternalServerError, "读取歌曲失败")
		return
	}
	queued := s.streamer.Prefetch(ctx, files)
	writeJSON(w, http.StatusOK, map[string]any{"queued": queued, "total": len(files)})
}
