package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"lyra/internal/api"
	"lyra/internal/auth"
	"lyra/internal/config"
	"lyra/internal/library"
	"lyra/internal/store"
)

func main() {
	slog.SetDefault(slog.New(slog.NewTextHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo})))
	cfg := config.Load()

	if err := os.MkdirAll(cfg.DataDir, 0o750); err != nil {
		slog.Error("cannot create data directory", "error", err)
		os.Exit(1)
	}
	db, err := store.Open(cfg.DataDir)
	if err != nil {
		slog.Error("cannot open database", "error", err)
		os.Exit(1)
	}
	defer db.Close()

	params := auth.DefaultParams(cfg.ArgonMemoryMiB, cfg.ArgonTime, cfg.ArgonThreads)
	authSvc, err := auth.NewService(db, params, cfg.SessionTTLDays)
	if err != nil {
		slog.Error("cannot initialize auth", "error", err)
		os.Exit(1)
	}
	coversDir := filepath.Join(cfg.DataDir, "covers")
	coverStore, err := library.NewCoverStore(db, coversDir, cfg.CoverSize, cfg.FFmpegPath)
	if err != nil {
		slog.Error("cannot initialize cover cache", "error", err)
		os.Exit(1)
	}
	transcodeDir := filepath.Join(cfg.DataDir, "transcodes")
	hotDir := filepath.Join(cfg.DataDir, "hotcache")
	streamer, err := library.NewStreamer(db, cfg.MusicDir, transcodeDir, hotDir, cfg.FFmpegPath, cfg.TranscodeCacheMB, cfg.HotCacheMB)
	if err != nil {
		slog.Error("cannot initialize audio cache", "error", err)
		os.Exit(1)
	}
	scanner := library.NewScanner(cfg, db, coverStore)

	// The HTTPS listener uses a persistent self-signed certificate stored on the
	// SSD. The mobile app pins its SHA-256 fingerprint on first connection.
	var tlsInfo api.TLSInfo
	if cfg.TLSPort != "" {
		info, err := api.EnsureTLSCert(cfg.DataDir)
		if err != nil {
			slog.Error("cannot prepare TLS certificate", "error", err)
		} else {
			tlsInfo = info
			cfg.TLSFingerprint = info.Fingerprint
		}
	}

	srv := api.New(cfg, db, authSvc, scanner, streamer)
	handler := srv.Handler()

	httpSrv := &http.Server{
		Addr:              ":" + cfg.Port,
		Handler:           handler,
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}
	var httpsSrv *http.Server
	if tlsInfo.CertFile != "" {
		httpsSrv = &http.Server{
			Addr:              ":" + cfg.TLSPort,
			Handler:           handler,
			TLSConfig:         api.ServerTLSConfig(),
			ReadHeaderTimeout: 10 * time.Second,
			IdleTimeout:       120 * time.Second,
		}
	}

	// Deliberately no startup scan and no filesystem watcher: the music disk is
	// only touched by POST /api/scan (admin, manual) and by audio streaming.
	go func() {
		// Housekeeping touches only the SSD-backed database.
		t := time.NewTicker(6 * time.Hour)
		defer t.Stop()
		for range t.C {
			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
			_ = db.DeleteExpiredSessions(ctx)
			cancel()
		}
	}()

	go func() {
		slog.Info("Lyra started", "version", cfg.Version, "listen", httpSrv.Addr, "tls_port", cfg.TLSPort,
			"tls_fingerprint_sha256", cfg.TLSFingerprint, "data_dir", cfg.DataDir, "music_dir", cfg.MusicDir,
			"hot_cache_mb", cfg.HotCacheMB, "scan_mode", "manual-only")
		if err := httpSrv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			slog.Error("server error", "error", err)
			os.Exit(1)
		}
	}()
	if httpsSrv != nil {
		go func() {
			if tlsInfo.Generated {
				slog.Info("generated self-signed TLS certificate", "cert", tlsInfo.CertFile, "fingerprint_sha256", tlsInfo.Fingerprint)
			}
			slog.Info("Lyra HTTPS listening", "addr", httpsSrv.Addr, "fingerprint_sha256", tlsInfo.Fingerprint)
			if err := httpsSrv.ListenAndServeTLS(tlsInfo.CertFile, tlsInfo.KeyFile); err != nil && !errors.Is(err, http.ErrServerClosed) {
				slog.Error("https server error", "error", err)
			}
		}()
	}

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)
	<-stop
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = httpSrv.Shutdown(ctx)
	if httpsSrv != nil {
		_ = httpsSrv.Shutdown(ctx)
	}
	slog.Info("Lyra stopped")
}
