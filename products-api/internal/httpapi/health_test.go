package httpapi_test

import (
	"net/http"
	"testing"

	"products-api/internal/httpapi"
)

func TestHealth(t *testing.T) {
	health := &httpapi.Health{}
	server := newServer(health)

	up := get(t, server, "/health")
	if up.Code != http.StatusOK || decode[map[string]string](t, up)["status"] != "UP" {
		t.Fatalf("before shutdown: status %d, want 200 UP", up.Code)
	}

	health.MarkDown() // what graceful shutdown does first

	down := get(t, server, "/health")
	if down.Code != http.StatusServiceUnavailable || decode[map[string]string](t, down)["status"] != "DOWN" {
		t.Fatalf("during shutdown: status %d, want 503 DOWN", down.Code)
	}
}
