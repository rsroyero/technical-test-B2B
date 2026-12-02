package httpapi

import (
	"net/http"
	"sync/atomic"
)

// Health reports whether the service accepts traffic. It turns DOWN when graceful shutdown starts,
// so load balancers and orchestrators stop sending new requests.
type Health struct {
	down atomic.Bool
}

func (h *Health) MarkDown() {
	h.down.Store(true)
}

type healthResponse struct {
	Status string `json:"status"`
}

func (h *Health) ServeHTTP(w http.ResponseWriter, _ *http.Request) {
	if h.down.Load() {
		writeJSON(w, "application/json", http.StatusServiceUnavailable, healthResponse{Status: "DOWN"})
		return
	}
	writeJSON(w, "application/json", http.StatusOK, healthResponse{Status: "UP"})
}
