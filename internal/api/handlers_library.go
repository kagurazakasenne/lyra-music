package api

import (
	"errors"
	"log/slog"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"lyra/internal/library"
	"lyra/internal/model"
	"lyra/internal/store"
)

func (s *Server) handleHome(w http.ResponseWriter, r *http.Request, u model.User) {
	ctx := r.Context()
	last := s.scanLastAt(ctx)
	stats, err := s.db.LibraryStats(ctx, last)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取音乐库")
		return
	}
	recent, err := s.db.ListRecentTracks(ctx, u.ID, 12)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取最近播放")
		return
	}
	favs, err := s.db.ListFavoriteTracks(ctx, u.ID, 8)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取收藏")
		return
	}
	favAlbums, err := s.db.ListFavoriteAlbums(ctx, u.ID, 8)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取收藏")
		return
	}
	recentAlbums, err := s.db.ListRecentAlbums(ctx, 10)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取专辑")
		return
	}
	favFolders, err := s.db.ListFavoriteFolders(ctx, u.ID, 8)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取收藏")
		return
	}
	favCats, err := s.db.ListFavoriteCategories(ctx, u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取收藏")
		return
	}
	writeJSON(w, http.StatusOK, model.HomeResponse{
		Stats: stats, Recent: recent, Favorites: favs, FavoriteAlbums: favAlbums, FavoriteFolders: favFolders,
		FavoriteCategories: favCats, RecentAlbums: recentAlbums, Scan: s.scanner.Status(),
	})
}

func (s *Server) handleRoam(w http.ResponseWriter, r *http.Request, u model.User) {
	limit := queryInt(r, "limit", 30)
	if limit < 1 {
		limit = 30
	}
	if limit > 100 {
		limit = 100
	}
	tracks, err := s.db.Roam(r.Context(), u.ID, limit)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "漫游选曲失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"tracks": tracks, "count": len(tracks)})
}

func (s *Server) handleScanStatus(w http.ResponseWriter, r *http.Request, _ model.User) {
	writeJSON(w, http.StatusOK, s.scanner.Status())
}

func (s *Server) handleStartScan(w http.ResponseWriter, r *http.Request, _ model.User) {
	if !s.scanner.Start() {
		writeError(w, http.StatusConflict, "扫描正在进行中")
		return
	}
	writeJSON(w, http.StatusAccepted, s.scanner.Status())
}

type folderDetailResponse struct {
	Folder      model.Folder       `json:"folder"`
	Breadcrumbs []model.Breadcrumb `json:"breadcrumbs"`
	Children    []model.Folder     `json:"children"`
	Tracks      []model.Track      `json:"tracks"`
}

func (s *Server) folderDetail(r *http.Request, u model.User, f model.Folder) (folderDetailResponse, error) {
	ctx := r.Context()
	crumbs, err := s.db.FolderBreadcrumbs(ctx, f)
	if err != nil {
		return folderDetailResponse{}, err
	}
	children, err := s.db.ListChildFolders(ctx, f.Path)
	if err != nil {
		return folderDetailResponse{}, err
	}
	tracks, err := s.db.ListFolderDirectTracks(ctx, u.ID, f.ID)
	if err != nil {
		return folderDetailResponse{}, err
	}
	if f.Path != "" {
		fav, cat, err := s.db.FolderFavoriteState(ctx, u.ID, f.ID)
		if err != nil {
			return folderDetailResponse{}, err
		}
		f.Favorite = fav
		f.CategoryID = cat
	}
	return folderDetailResponse{Folder: f, Breadcrumbs: crumbs, Children: children, Tracks: tracks}, nil
}

func (s *Server) handleRootFolder(w http.ResponseWriter, r *http.Request, u model.User) {
	f, err := s.db.GetRootFolder(r.Context())
	if err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "音乐库尚未扫描")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取文件夹")
		return
	}
	resp, err := s.folderDetail(r, u, f)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取文件夹")
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleFolder(w http.ResponseWriter, r *http.Request, u model.User) {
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
		writeError(w, http.StatusInternalServerError, "无法读取文件夹")
		return
	}
	resp, err := s.folderDetail(r, u, f)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取文件夹")
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleFolderTracks(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的文件夹")
		return
	}
	if _, err := s.db.GetFolder(r.Context(), id); err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "文件夹不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取文件夹")
		return
	}
	tracks, err := s.db.ListFolderTracks(r.Context(), u.ID, id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取文件夹歌曲")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"tracks": tracks, "total": len(tracks)})
}

func (s *Server) handleTracks(w http.ResponseWriter, r *http.Request, u model.User) {
	sortBy := r.URL.Query().Get("sort")
	all := r.URL.Query().Get("all") == "1"
	limit := queryInt(r, "limit", 100)
	if limit > 500 {
		limit = 500
	}
	if all {
		limit = 0
	}
	offset := queryInt(r, "offset", 0)
	if offset < 0 {
		offset = 0
	}
	tracks, total, err := s.db.ListTracks(r.Context(), u.ID, sortBy, limit, offset)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取歌曲")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"tracks": tracks, "total": total, "limit": limit, "offset": offset})
}

func (s *Server) handleTrackDetail(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的歌曲")
		return
	}
	d, err := s.db.GetTrackDetail(r.Context(), u.ID, id)
	if err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "歌曲不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取歌曲信息")
		return
	}
	d.AbsolutePath = library.LoadRoots(r.Context(), s.db, s.cfg.MusicDir).DisplayPath(d.FilePath, s.cfg.MusicDir, s.cfg.MusicDisplayRoot)
	writeJSON(w, http.StatusOK, d)
}

func (s *Server) handleStream(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的歌曲")
		return
	}
	f, err := s.db.GetTrackFile(r.Context(), id)
	if err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "歌曲不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取歌曲")
		return
	}
	s.streamer.Serve(w, r, f)
}

func (s *Server) handleAddFavorite(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的歌曲")
		return
	}
	catID, err := decodeOptionalCategoryID(w, r)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.db.AddFavorite(r.Context(), u.ID, id, catID); err != nil {
		switch {
		case errors.Is(err, store.ErrCategoryNotFound):
			writeError(w, http.StatusNotFound, "分类不存在")
		case store.NotFound(err):
			writeError(w, http.StatusNotFound, "歌曲不存在")
		default:
			writeError(w, http.StatusInternalServerError, "收藏失败")
		}
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleRemoveFavorite(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的歌曲")
		return
	}
	if err := s.db.RemoveFavorite(r.Context(), u.ID, id); err != nil {
		writeError(w, http.StatusInternalServerError, "取消收藏失败")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleAlbums(w http.ResponseWriter, r *http.Request, _ model.User) {
	limit := queryInt(r, "limit", 100)
	if limit > 500 {
		limit = 500
	}
	offset := queryInt(r, "offset", 0)
	albums, total, err := s.db.ListAlbums(r.Context(), r.URL.Query().Get("sort"), limit, offset)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取专辑")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"albums": albums, "total": total, "limit": limit, "offset": offset})
}

func (s *Server) handleAlbum(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的专辑")
		return
	}
	album, err := s.db.GetAlbum(r.Context(), id)
	if err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "专辑不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取专辑")
		return
	}
	fav, cat, err := s.db.AlbumFavoriteState(r.Context(), u.ID, id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取专辑")
		return
	}
	album.Favorite = fav
	album.CategoryID = cat
	tracks, err := s.db.ListAlbumTracks(r.Context(), u.ID, id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取专辑歌曲")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"album": album, "tracks": tracks})
}

func (s *Server) handleArtists(w http.ResponseWriter, r *http.Request, _ model.User) {
	limit := queryInt(r, "limit", 200)
	if limit > 500 {
		limit = 500
	}
	offset := queryInt(r, "offset", 0)
	artists, total, err := s.db.ListArtists(r.Context(), limit, offset)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取歌手")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"artists": artists, "total": total, "limit": limit, "offset": offset})
}

func (s *Server) handleArtist(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的歌手")
		return
	}
	artist, err := s.db.GetArtist(r.Context(), id)
	if err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "歌手不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取歌手")
		return
	}
	albums, err := s.db.ListAlbumsByArtist(r.Context(), id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取歌手专辑")
		return
	}
	tracks, err := s.db.ListArtistTracks(r.Context(), u.ID, id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取歌手歌曲")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"artist": artist, "albums": albums, "tracks": tracks})
}

func (s *Server) handleGenres(w http.ResponseWriter, r *http.Request, _ model.User) {
	genres, err := s.db.ListGenres(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取风格")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"genres": genres})
}

func (s *Server) handleGenre(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的风格")
		return
	}
	genre, err := s.db.GetGenre(r.Context(), id)
	if err != nil {
		if store.NotFound(err) {
			writeError(w, http.StatusNotFound, "风格不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取风格")
		return
	}
	tracks, err := s.db.ListGenreTracks(r.Context(), u.ID, id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取风格歌曲")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"genre": genre, "tracks": tracks})
}

func (s *Server) handleSearch(w http.ResponseWriter, r *http.Request, u model.User) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	limit := queryInt(r, "limit", 20)
	if limit < 1 || limit > 50 {
		limit = 20
	}
	if q == "" {
		writeJSON(w, http.StatusOK, model.SearchResponse{
			Query: "", Tracks: []model.Track{}, Albums: []model.Album{}, Artists: []model.Artist{}, Genres: []model.Genre{}, Folders: []model.Folder{},
		})
		return
	}
	res, err := s.db.Search(r.Context(), u.ID, q, limit)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "搜索失败")
		return
	}
	writeJSON(w, http.StatusOK, res)
}

func (s *Server) handleCover(w http.ResponseWriter, r *http.Request, _ model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的封面")
		return
	}
	c, err := s.db.GetCover(r.Context(), id)
	if err != nil {
		if store.NotFound(err) {
			http.NotFound(w, r)
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取封面")
		return
	}
	etag := `"` + c.Hash + `"`
	if r.Header.Get("If-None-Match") == etag {
		w.Header().Set("ETag", etag)
		w.WriteHeader(http.StatusNotModified)
		return
	}
	path := filepath.Join(s.cfg.DataDir, "covers", c.FileName)
	f, err := os.Open(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			http.NotFound(w, r)
			return
		}
		writeError(w, http.StatusInternalServerError, "无法读取封面")
		return
	}
	defer f.Close()
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	w.Header().Set("ETag", etag)
	http.ServeContent(w, r, c.FileName, time.Unix(c.CreatedAt, 0), f)
}

var _ = slog.Info
