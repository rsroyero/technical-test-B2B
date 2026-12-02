package main

import (
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"products-api/internal/httpapi"
)

// Graceful shutdown must let an in-flight request finish and turn /health DOWN.
func TestShutdown_FinishesInFlightRequests(t *testing.T) {
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	health := &httpapi.Health{}
	started := make(chan struct{})

	mux := http.NewServeMux()
	mux.Handle("GET /health", health)
	mux.HandleFunc("GET /slow", func(w http.ResponseWriter, _ *http.Request) {
		close(started)
		time.Sleep(200 * time.Millisecond)
		w.WriteHeader(http.StatusOK)
	})

	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	server := &http.Server{Handler: mux, ReadHeaderTimeout: time.Second}
	go func() { _ = server.Serve(listener) }()

	result := make(chan int, 1)
	go func() {
		resp, err := http.Get("http://" + listener.Addr().String() + "/slow")
		if err != nil {
			result <- -1
			return
		}
		resp.Body.Close()
		result <- resp.StatusCode
	}()
	<-started

	cfg := config{ShutdownTimeout: 5 * time.Second}
	if err := shutdown(server, health, cfg, logger); err != nil {
		t.Fatalf("shutdown returned error: %v", err)
	}

	if status := <-result; status != http.StatusOK {
		t.Errorf("in-flight request got status %d, want 200", status)
	}
	healthRec := httptest.NewRecorder()
	health.ServeHTTP(healthRec, httptest.NewRequest(http.MethodGet, "/health", nil))
	if healthRec.Code != http.StatusServiceUnavailable {
		t.Errorf("health status after shutdown = %d, want 503", healthRec.Code)
	}
	if _, err := http.Get("http://" + listener.Addr().String() + "/health"); err == nil {
		t.Error("server still accepts new connections after shutdown")
	}
}

func TestNewHandler_FaultInjectionOnlyWhenEnabled(t *testing.T) {
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))

	for _, tc := range []struct {
		enabled    bool
		wantStatus int
	}{
		{enabled: false, wantStatus: http.StatusNotFound}, // PRD-FAIL-503 is just an unknown product
		{enabled: true, wantStatus: http.StatusServiceUnavailable},
	} {
		cfg := config{FaultInjection: tc.enabled, FaultSlowDelay: time.Second}
		server := httptest.NewServer(newHandler(cfg, &httpapi.Health{}, logger))
		defer server.Close()

		resp, err := http.Get(server.URL + "/products/PRD-FAIL-503?market=MX")
		if err != nil {
			t.Fatalf("request failed: %v", err)
		}
		resp.Body.Close()

		if resp.StatusCode != tc.wantStatus {
			t.Errorf("fault injection %v: status %d, want %d", tc.enabled, resp.StatusCode, tc.wantStatus)
		}
	}
}
