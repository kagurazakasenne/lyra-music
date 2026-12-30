package api

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"log/slog"
	"mime"
	"net"
	"net/http"
	"path"
	"path/filepath"
	"runtime/debug"
	"strconv"
	"strings"
	"time"

	"lyra/internal/auth"
	"lyra/internal/config"
	"lyra/internal/library"
	"lyra/internal/model"
	"lyra/internal/store"
	"lyra/internal/web"
)

const (
	sessionCookie = "lyra_session"
	csrfHeader    = "X-Requested-With"
	csrfValue     = "lyra"
)

type Server struct {
	cfg      config.Config
	db       *store.Store
	auth     *auth.Service
	scanner  *library.Scanner
	streamer *library.Streamer
	limiter  *loginLimiter
	mux      *http.ServeMux
	webFS    fs.FS
	handler  http.Handler
}

func New(cfg config.Config, db *store.Store, authSvc *auth.Service, scanner *library.Scanner, streamer *library.Streamer) *Server {
	s := &Server{
		cfg: cfg, db: db, auth: authSvc, scanner: scanner, streamer: streamer,
		limiter: newLoginLimiter(8, 15*time.Minute), mux: http.NewServeMux(), webFS: web.Dist(),
	}
	s.routes()
	s.handler = s.middleware(s.mux)
	return s
}

func (s *Server) Handler() http.Handler { return s.handler }

type authedHandler func(http.ResponseWriter, *http.Request, model.User)

func (s *Server) routes() {
	m := s.mux
	m.HandleFunc("GET /api/health", s.handleHealth)

	m.HandleFunc("GET /api/auth/status", s.handleAuthStatus)
	m.HandleFunc("POST /api/auth/setup", s.handleSetup)
	m.HandleFunc("POST /api/auth/login", s.handleLogin)
	m.HandleFunc("POST /api/auth/logout", s.handleLogout)
	m.HandleFunc("GET /api/auth/me", s.authed(s.handleMe))
	m.HandleFunc("PATCH /api/me", s.authed(s.handleUpdateProfile))
	m.HandleFunc("POST /api/auth/change-password", s.authed(s.handleChangePassword))
	m.HandleFunc("GET /api/me/profile", s.authed(s.handleProfile))
	m.HandleFunc("GET /api/me/favorites/ids", s.authed(s.handleFavoriteIDs))
	m.HandleFunc("GET /api/me/favorite-categories", s.authed(s.handleFavoriteCategories))
	m.HandleFunc("POST /api/me/favorite-categories", s.authed(s.handleCreateFavoriteCategory))
	m.HandleFunc("PATCH /api/me/favorite-categories/{id}", s.authed(s.handleRenameFavoriteCategory))
	m.HandleFunc("DELETE /api/me/favorite-categories/{id}", s.authed(s.handleDeleteFavoriteCategory))
	m.HandleFunc("PUT /api/me/favorites/{kind}/{id}/category", s.authed(s.handleSetFavoriteCategory))
	m.HandleFunc("POST /api/me/recent", s.authed(s.handleRecordPlay))

	m.HandleFunc("GET /api/users", s.admin(s.handleListUsers))
	m.HandleFunc("POST /api/users", s.admin(s.handleCreateUser))
	m.HandleFunc("DELETE /api/users/{id}", s.admin(s.handleDeleteUser))

	m.HandleFunc("GET /api/home", s.authed(s.handleHome))
	m.HandleFunc("GET /api/roam", s.authed(s.handleRoam))
	m.HandleFunc("GET /api/scan/status", s.authed(s.handleScanStatus))
	m.HandleFunc("POST /api/scan", s.admin(s.handleStartScan))

	m.HandleFunc("GET /api/settings/library", s.admin(s.handleGetLibrarySettings))
	m.HandleFunc("PUT /api/settings/library", s.admin(s.handlePutLibrarySettings))
	m.HandleFunc("GET /api/cache/status", s.authed(s.handleCacheStatus))
	m.HandleFunc("PUT /api/settings/cache", s.admin(s.handlePutCacheSettings))
	m.HandleFunc("POST /api/cache/prefetch", s.authed(s.handlePrefetch))

	m.HandleFunc("GET /api/folders/root", s.authed(s.handleRootFolder))
	m.HandleFunc("GET /api/folders/{id}", s.authed(s.handleFolder))
	m.HandleFunc("GET /api/folders/{id}/tracks", s.authed(s.handleFolderTracks))
	m.HandleFunc("PUT /api/folders/{id}/favorite", s.authed(s.handleAddFolderFavorite))
	m.HandleFunc("DELETE /api/folders/{id}/favorite", s.authed(s.handleRemoveFolderFavorite))

	m.HandleFunc("GET /api/tracks", s.authed(s.handleTracks))
	m.HandleFunc("GET /api/tracks/{id}", s.authed(s.handleTrackDetail))
	m.HandleFunc("GET /api/tracks/{id}/stream", s.authed(s.handleStream))
	m.HandleFunc("PUT /api/tracks/{id}/favorite", s.authed(s.handleAddFavorite))
	m.HandleFunc("DELETE /api/tracks/{id}/favorite", s.authed(s.handleRemoveFavorite))

	m.HandleFunc("GET /api/albums", s.authed(s.handleAlbums))
	m.HandleFunc("GET /api/albums/{id}", s.authed(s.handleAlbum))
	m.HandleFunc("PUT /api/albums/{id}/favorite", s.authed(s.handleAddAlbumFavorite))
	m.HandleFunc("DELETE /api/albums/{id}/favorite", s.authed(s.handleRemoveAlbumFavorite))
	m.HandleFunc("GET /api/artists", s.authed(s.handleArtists))
	m.HandleFunc("GET /api/artists/{id}", s.authed(s.handleArtist))
	m.HandleFunc("GET /api/genres", s.authed(s.handleGenres))
	m.HandleFunc("GET /api/genres/{id}", s.authed(s.handleGenre))
	m.HandleFunc("GET /api/search", s.authed(s.handleSearch))
	m.HandleFunc("GET /api/covers/{id}", s.authed(s.handleCover))

	m.HandleFunc("/", s.handleStatic)
}

// ---------- middleware ----------

type statusWriter struct {
	http.ResponseWriter
	status int
	bytes  int
}

func (w *statusWriter) WriteHeader(code int) {
	w.status = code
	w.ResponseWriter.WriteHeader(code)
}

func (w *statusWriter) Write(b []byte) (int, error) {
	if w.status == 0 {
		w.status = http.StatusOK
	}
	n, err := w.ResponseWriter.Write(b)
	w.bytes += n
	return n, err
}

func (s *Server) middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		sw := &statusWriter{ResponseWriter: w}
		defer func() {
			if rec := recover(); rec != nil {
				slog.Error("panic", "error", rec, "path", r.URL.Path, "stack", string(debug.Stack()))
				if sw.status == 0 {
					writeError(sw, http.StatusInternalServerError, "服务器内部错误")
				}
			}
			if strings.HasPrefix(r.URL.Path, "/api/") && r.URL.Path != "/api/health" {
				slog.Info("http", "method", r.Method, "path", r.URL.Path, "status", sw.status, "ms", time.Since(start).Milliseconds())
			}
		}()

		// Security headers apply to every response.
		h := sw.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("X-Frame-Options", "DENY")
		h.Set("Referrer-Policy", "same-origin")
		h.Set("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
		h.Set("Cross-Origin-Opener-Policy", "same-origin")
		h.Set("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; font-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'; manifest-src 'self'")
		if s.isHTTPS(r) {
			h.Set("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
		}

		// CSRF: every state-changing API call must carry a custom header. Browsers
		// cannot add it cross-origin without a CORS preflight, which this server
		// never grants. Cookies are also HttpOnly + SameSite=Strict.
		if strings.HasPrefix(r.URL.Path, "/api/") {
			switch r.Method {
			case http.MethodGet, http.MethodHead, http.MethodOptions:
			default:
				if r.Header.Get(csrfHeader) != csrfValue {
					writeError(sw, http.StatusForbidden, "请求校验失败，请刷新页面后重试")
					return
				}
			}
		}
		next.ServeHTTP(sw, r)
	})
}

// ---------- auth helpers ----------

func (s *Server) isHTTPS(r *http.Request) bool {
	if r.TLS != nil {
		return true
	}
	switch s.cfg.CookieSecure {
	case "true":
		return true
	case "false":
		return false
	default:
		return strings.EqualFold(r.Header.Get("X-Forwarded-Proto"), "https")
	}
}

func (s *Server) setSessionCookie(w http.ResponseWriter, r *http.Request, token string, expires int64) {
	http.SetCookie(w, &http.Cookie{
		Name: sessionCookie, Value: token, Path: "/", HttpOnly: true,
		Secure: s.isHTTPS(r), SameSite: http.SameSiteStrictMode,
		Expires: time.Unix(expires, 0), MaxAge: int(time.Until(time.Unix(expires, 0)).Seconds()),
	})
}

func (s *Server) clearSessionCookie(w http.ResponseWriter, r *http.Request) {
	http.SetCookie(w, &http.Cookie{
		Name: sessionCookie, Value: "", Path: "/", HttpOnly: true,
		Secure: s.isHTTPS(r), SameSite: http.SameSiteStrictMode, MaxAge: -1, Expires: time.Unix(0, 0),
	})
}

func (s *Server) cookieToken(r *http.Request) string {
	c, err := r.Cookie(sessionCookie)
	if err != nil {
		return ""
	}
	return c.Value
}

func (s *Server) currentUser(r *http.Request) (model.User, bool) {
	u, err := s.auth.Authenticate(r.Context(), s.cookieToken(r))
	if err != nil {
		return model.User{}, false
	}
	return u, true
}

func (s *Server) authed(h authedHandler) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		u, ok := s.currentUser(r)
		if !ok {
			writeError(w, http.StatusUnauthorized, "登录状态已失效，请重新登录")
			return
		}
		h(w, r, u)
	}
}

func (s *Server) admin(h authedHandler) http.HandlerFunc {
	return s.authed(func(w http.ResponseWriter, r *http.Request, u model.User) {
		if u.Role != "admin" {
			writeError(w, http.StatusForbidden, "需要管理员权限")
			return
		}
		h(w, r, u)
	})
}

func (s *Server) clientIP(r *http.Request) string {
	if s.cfg.TrustProxy {
		if xff := r.Header.Get("X-Forwarded-For"); xff != "" {
			if i := strings.IndexByte(xff, ','); i > 0 {
				xff = xff[:i]
			}
			if ip := strings.TrimSpace(xff); ip != "" {
				return ip
			}
		}
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

// ---------- response helpers ----------

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	if v != nil {
		_ = json.NewEncoder(w).Encode(v)
	}
}

func writeError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}

func decodeJSON(w http.ResponseWriter, r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
	dec := json.NewDecoder(r.Body)
	if err := dec.Decode(dst); err != nil {
		return errors.New("请求内容格式不正确")
	}
	return nil
}

func parseID(r *http.Request, name string) (int64, bool) {
	id, err := strconv.ParseInt(r.PathValue(name), 10, 64)
	return id, err == nil && id > 0
}

func queryInt(r *http.Request, name string, fallback int) int {
	v, err := strconv.Atoi(r.URL.Query().Get(name))
	if err != nil {
		return fallback
	}
	return v
}

func (s *Server) scanLastAt(ctx context.Context) int64 {
	raw, err := s.db.GetMeta(ctx, "last_scan_at")
	if err != nil {
		return 0
	}
	v, _ := strconv.ParseInt(raw, 10, 64)
	return v
}

// ---------- health ----------

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 2*time.Second)
	defer cancel()
	var one int
	if err := s.db.DB.QueryRowContext(ctx, `SELECT 1`).Scan(&one); err != nil {
		writeError(w, http.StatusServiceUnavailable, "database unavailable")
		return
	}
	resp := map[string]any{
		"status": "ok", "name": "Lyra", "version": s.cfg.Version, "time": time.Now().Unix(),
		"storage": "idle", "hdd_access": "manual-scan-and-playback-only",
	}
	if s.cfg.TLSFingerprint != "" {
		resp["tls_fingerprint"] = s.cfg.TLSFingerprint
		resp["tls_port"] = s.cfg.TLSPort
	}
	writeJSON(w, http.StatusOK, resp)
}

// ---------- static SPA ----------

var staticTypes = map[string]string{
	".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8",
	".mjs": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8",
	".json": "application/json; charset=utf-8", ".svg": "image/svg+xml",
	".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".webp": "image/webp",
	".ico": "image/x-icon", ".woff2": "font/woff2", ".webmanifest": "application/manifest+json",
	".txt": "text/plain; charset=utf-8", ".map": "application/json",
}

func (s *Server) handleStatic(w http.ResponseWriter, r *http.Request) {
	if strings.HasPrefix(r.URL.Path, "/api/") {
		writeError(w, http.StatusNotFound, "接口不存在")
		return
	}
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		w.Header().Set("Allow", "GET, HEAD")
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	name := strings.TrimPrefix(path.Clean(r.URL.Path), "/")
	if name == "" || name == "." {
		name = "index.html"
	}
	f, err := s.webFS.Open(name)
	if err != nil {
		name = "index.html"
		f, err = s.webFS.Open(name)
		if err != nil {
			http.Error(w, "frontend not built", http.StatusNotFound)
			return
		}
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || st.IsDir() {
		http.NotFound(w, r)
		return
	}
	data, err := io.ReadAll(f)
	if err != nil {
		http.Error(w, "read error", http.StatusInternalServerError)
		return
	}
	ext := strings.ToLower(filepath.Ext(name))
	ct := staticTypes[ext]
	if ct == "" {
		ct = mime.TypeByExtension(ext)
	}
	if ct == "" {
		ct = http.DetectContentType(data)
	}
	w.Header().Set("Content-Type", ct)
	switch {
	case name == "index.html":
		w.Header().Set("Cache-Control", "no-cache")
	case strings.HasPrefix(name, "assets/"):
		w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
	default:
		w.Header().Set("Cache-Control", "public, max-age=3600")
	}
	http.ServeContent(w, r, name, st.ModTime(), bytes.NewReader(data))
}
