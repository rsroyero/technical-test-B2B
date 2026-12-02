// Command products-api serves the product catalog per market over HTTP.
//
// This is the composition root: it reads configuration, wires the catalog, the storage and the
// HTTP transport together, and owns the server lifecycle (start and graceful shutdown).
package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"products-api/internal/faults"
	"products-api/internal/httpapi"
	"products-api/internal/product"
	"products-api/internal/product/memory"
)

func main() {
	if err := run(); err != nil {
		slog.Error("products-api stopped with error", "error", err)
		os.Exit(1)
	}
}

func run() error {
	cfg, err := loadConfig(os.Getenv)
	if err != nil {
		return err
	}
	logger := slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: cfg.LogLevel}))

	health := &httpapi.Health{}
	server := &http.Server{
		Addr:              fmt.Sprintf(":%d", cfg.Port),
		Handler:           newHandler(cfg, health, logger),
		ReadHeaderTimeout: 2 * time.Second,
		ReadTimeout:       5 * time.Second,
		WriteTimeout:      10 * time.Second,
		IdleTimeout:       60 * time.Second,
		ErrorLog:          slog.NewLogLogger(logger.Handler(), slog.LevelWarn),
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	serverErr := make(chan error, 1)
	go func() {
		logger.Info("products-api listening", "port", cfg.Port, "faultInjection", cfg.FaultInjection)
		serverErr <- server.ListenAndServe()
	}()

	select {
	case err := <-serverErr:
		return fmt.Errorf("server failed: %w", err)
	case <-ctx.Done():
	}

	return shutdown(server, health, cfg, logger)
}

func newHandler(cfg config, health *httpapi.Health, logger *slog.Logger) http.Handler {
	catalog := product.NewService(memory.NewSeeded())
	handler := httpapi.NewRouter(catalog, health, logger)

	if cfg.FaultInjection {
		logger.Warn("fault injection is ENABLED: special product IDs return simulated failures")
		handler = faults.Middleware(handler, cfg.FaultSlowDelay)
	}
	return httpapi.WithObservability(handler, logger)
}

// shutdown stops the server gracefully:
//  1. /health turns DOWN so no new traffic is routed here;
//  2. after the drain delay, the server stops accepting connections;
//  3. in-flight requests get up to ShutdownTimeout to finish.
func shutdown(server *http.Server, health *httpapi.Health, cfg config, logger *slog.Logger) error {
	logger.Info("shutdown started", "drainDelay", cfg.ShutdownDrainDelay.String(), "timeout", cfg.ShutdownTimeout.String())
	health.MarkDown()
	time.Sleep(cfg.ShutdownDrainDelay)

	ctx, cancel := context.WithTimeout(context.Background(), cfg.ShutdownTimeout)
	defer cancel()
	if err := server.Shutdown(ctx); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return fmt.Errorf("graceful shutdown did not complete: %w", err)
	}
	logger.Info("shutdown completed")
	return nil
}
