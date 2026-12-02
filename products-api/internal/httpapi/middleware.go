package httpapi

import (
	"log/slog"
	"net/http"
	"runtime/debug"
	"time"
)

// WithObservability wraps a handler with panic recovery and an access log.
func WithObservability(next http.Handler, logger *slog.Logger) http.Handler {
	return accessLog(recoverPanics(next, logger), logger)
}

// recoverPanics turns an unexpected panic into a 500 response. The stack trace goes to the log
// only; the client never sees internal details.
func recoverPanics(next http.Handler, logger *slog.Logger) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if rec := recover(); rec != nil {
				if rec == http.ErrAbortHandler {
					panic(rec) // deliberate abort: let net/http close the connection
				}
				logger.ErrorContext(r.Context(), "panic while handling request",
					"panic", rec, "stack", string(debug.Stack()))
				WriteProblem(w, r, http.StatusInternalServerError, CodeInternalError, "Unexpected error")
			}
		}()
		next.ServeHTTP(w, r)
	})
}

// accessLog records one structured line per request.
func accessLog(next http.Handler, logger *slog.Logger) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rec := &statusRecorder{ResponseWriter: w, status: http.StatusOK}

		next.ServeHTTP(rec, r)

		logger.InfoContext(r.Context(), "request handled",
			"method", r.Method,
			"path", r.URL.Path,
			"query", r.URL.RawQuery,
			"status", rec.status,
			"durationMs", time.Since(start).Milliseconds(),
		)
	})
}

// statusRecorder captures the status code written by the next handler.
type statusRecorder struct {
	http.ResponseWriter
	status      int
	wroteHeader bool
}

func (s *statusRecorder) WriteHeader(code int) {
	if !s.wroteHeader {
		s.status = code
		s.wroteHeader = true
	}
	s.ResponseWriter.WriteHeader(code)
}

func (s *statusRecorder) Unwrap() http.ResponseWriter {
	return s.ResponseWriter
}
