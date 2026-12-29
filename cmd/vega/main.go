package main

import (
	"context"
	"crypto/tls"
	"errors"
	"flag"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"vega/internal/api"
	"vega/internal/auth"
	"vega/internal/config"
	"vega/internal/library"
	"vega/internal/store"
)

func main() {
	showVersion := flag.Bool("version", false, "print version and exit")
	flag.Parse()
	cfg := config.Load()
	if *showVersion {
		fmt.Printf("Vega %s\n", cfg.Version)
		return
	}

	level := slog.LevelInfo
	switch strings.ToLower(os.Getenv("VEGA_LOG_LEVEL")) {
	case "debug":
		level = slog.LevelDebug
	case "warn":
		level = slog.LevelWarn
	case "error":
		level = slog.LevelError
	}
	slog.SetDefault(slog.New(slog.NewTextHandler(os.Stdout, &slog.HandlerOptions{Level: level})))

	if err := run(cfg); err != nil {
		slog.Error("fatal", "error", err)
		os.Exit(1)
	}
}

func run(cfg config.Config) error {
	if err := os.MkdirAll(cfg.DataDir, 0o750); err != nil {
		return fmt.Errorf("create data dir: %w", err)
	}

	tlsInfo, err := api.EnsureTLSCert(cfg.DataDir)
	if err != nil {
		return fmt.Errorf("tls cert: %w", err)
	}
	cfg.TLSFingerprint = tlsInfo.Fingerprint

	db, err := store.Open(cfg.DataDir)
	if err != nil {
		return err
	}
	defer db.Close()

	if err := db.DeleteExpiredSessions(context.Background()); err != nil {
		slog.Warn("cleanup sessions failed", "error", err)
	}

	images, err := library.NewImageStore(filepath.Join(cfg.DataDir, "images"), cfg.FFmpegPath)
	if err != nil {
		return fmt.Errorf("image store: %w", err)
	}
	authSvc, err := auth.NewService(db,
		auth.DefaultParams(cfg.ArgonMemoryMiB, cfg.ArgonTime, cfg.ArgonThreads), cfg.SessionTTLDays)
	if err != nil {
		return fmt.Errorf("auth service: %w", err)
	}
	scanner := library.NewScanner(cfg, db, images)
	engine, err := library.NewEngine(cfg, db)
	if err != nil {
		return fmt.Errorf("media engine: %w", err)
	}
	subs, err := library.NewSubtitleService(db, cfg.FFmpegPath, cfg.DataDir)
	if err != nil {
		return fmt.Errorf("subtitle service: %w", err)
	}

	for _, bin := range []string{cfg.FFmpegPath, cfg.FFprobePath} {
		if _, err := exec.LookPath(bin); err != nil {
			slog.Warn("ffmpeg tool not found; scanning and transcoding will not work", "binary", bin)
		}
	}

	handler := api.New(cfg, db, authSvc, images, scanner, engine, subs, tlsInfo).Handler()

	httpSrv := &http.Server{
		Addr:              ":" + cfg.Port,
		Handler:           handler,
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}
	cert, err := tls.LoadX509KeyPair(tlsInfo.CertFile, tlsInfo.KeyFile)
	if err != nil {
		return fmt.Errorf("load tls cert: %w", err)
	}
	tlsCfg := api.ServerTLSConfig()
	tlsCfg.Certificates = []tls.Certificate{cert}
	httpsSrv := &http.Server{
		Addr:              ":" + cfg.TLSPort,
		Handler:           handler,
		TLSConfig:         tlsCfg,
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}

	// Expired sessions are swept every 6 hours; no media disk is touched here.
	stopCleanup := make(chan struct{})
	go func() {
		t := time.NewTicker(6 * time.Hour)
		defer t.Stop()
		for {
			select {
			case <-t.C:
				if err := db.DeleteExpiredSessions(context.Background()); err != nil {
					slog.Warn("cleanup sessions failed", "error", err)
				}
			case <-stopCleanup:
				return
			}
		}
	}()

	errCh := make(chan error, 2)
	go func() {
		slog.Info("http listening", "addr", httpSrv.Addr)
		if err := httpSrv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- fmt.Errorf("http server: %w", err)
		}
	}()
	go func() {
		slog.Info("https listening", "addr", httpsSrv.Addr, "tls_fingerprint", tlsInfo.Fingerprint)
		if err := httpsSrv.ListenAndServeTLS("", ""); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- fmt.Errorf("https server: %w", err)
		}
	}()

	slog.Info("Vega started", "version", cfg.Version, "data_dir", cfg.DataDir,
		"http_port", cfg.Port, "https_port", cfg.TLSPort, "tls_fingerprint", tlsInfo.Fingerprint,
		"hw_accel_available", engine.HWAvailable(), "startup_scan", "disabled")

	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, syscall.SIGINT, syscall.SIGTERM)

	var runErr error
	select {
	case sig := <-sigCh:
		slog.Info("shutting down", "signal", sig.String())
	case err := <-errCh:
		runErr = err
	}

	close(stopCleanup)
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = httpSrv.Shutdown(ctx)
	_ = httpsSrv.Shutdown(ctx)
	return runErr
}
