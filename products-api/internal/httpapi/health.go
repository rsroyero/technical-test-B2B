package httpapi

import (
	"net/http"
	"sync/atomic"
)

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
		writeJSON(w, contentTypeJSON, http.StatusServiceUnavailable, healthResponse{Status: "DOWN"})
		return
	}
	writeJSON(w, contentTypeJSON, http.StatusOK, healthResponse{Status: "UP"})
}
