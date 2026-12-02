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
