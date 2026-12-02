// Package faults simulates failures of products-api for local demos and integration tests of
// order-processor (retries, TECHNICAL_FAILURE, DLT). It is only wired in when
// FAULT_INJECTION_ENABLED=true, and the catalog code does not know it exists.
//
// Special product IDs:
//
//	PRD-FAIL-500  → 500 INTERNAL_ERROR
//	PRD-FAIL-503  → 503 SERVICE_UNAVAILABLE with Retry-After
//	PRD-FAIL-429  → 429 RATE_LIMITED with Retry-After
//	PRD-SLOW      → waits SlowDelay before answering (exceeds the consumer timeout)
package faults

import (
	"net/http"
	"strings"
	"time"

	"products-api/internal/httpapi"
)

const (
	IDFail500 = "PRD-FAIL-500"
	IDFail503 = "PRD-FAIL-503"
	IDFail429 = "PRD-FAIL-429"
	IDSlow    = "PRD-SLOW"
)

const retryAfter = 1 * time.Second

// Middleware intercepts requests for the special product IDs and lets every other request through.
func Middleware(next http.Handler, slowDelay time.Duration) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch productIDFromPath(r.URL.Path) {
		case IDFail500:
			httpapi.WriteProblem(w, r, http.StatusInternalServerError, httpapi.CodeInternalError, "Simulated failure")
		case IDFail503:
			httpapi.SetRetryAfter(w, retryAfter)
			httpapi.WriteProblem(w, r, http.StatusServiceUnavailable, httpapi.CodeServiceUnavailable, "Simulated failure")
		case IDFail429:
			httpapi.SetRetryAfter(w, retryAfter)
			httpapi.WriteProblem(w, r, http.StatusTooManyRequests, httpapi.CodeRateLimited, "Simulated failure")
		case IDSlow:
			select {
			case <-time.After(slowDelay):
				next.ServeHTTP(w, r)
			case <-r.Context().Done():
				// The client gave up: stop working instead of holding resources. The answer
				// matches an interrupted lookup of the real handler, so the access log is truthful.
				httpapi.WriteProblem(w, r, http.StatusServiceUnavailable, httpapi.CodeServiceUnavailable,
					"The request was interrupted before completion")
			}
		default:
			next.ServeHTTP(w, r)
		}
	})
}

func productIDFromPath(path string) string {
	id, found := strings.CutPrefix(path, "/products/")
	if !found {
		return ""
	}
	return id
}
