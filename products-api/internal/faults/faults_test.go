package faults_test

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"products-api/internal/faults"
)

// okHandler stands for the real API: it answers 200 and records that it was reached.
type okHandler struct{ reached bool }

func (h *okHandler) ServeHTTP(w http.ResponseWriter, _ *http.Request) {
	h.reached = true
	w.WriteHeader(http.StatusOK)
}

func TestMiddleware_SimulatedFailures(t *testing.T) {
	tests := []struct {
		id             string
		wantStatus     int
		wantRetryAfter bool
	}{
		{id: faults.IDFail500, wantStatus: http.StatusInternalServerError},
		{id: faults.IDFail503, wantStatus: http.StatusServiceUnavailable, wantRetryAfter: true},
		{id: faults.IDFail429, wantStatus: http.StatusTooManyRequests, wantRetryAfter: true},
	}

	for _, tc := range tests {
		t.Run(tc.id, func(t *testing.T) {
			next := &okHandler{}
			rec := httptest.NewRecorder()

			faults.Middleware(next, time.Second).ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/products/"+tc.id+"?market=MX", nil))

			if rec.Code != tc.wantStatus {
				t.Errorf("status = %d, want %d", rec.Code, tc.wantStatus)
			}
			if got := rec.Header().Get("Retry-After") != ""; got != tc.wantRetryAfter {
				t.Errorf("Retry-After present = %v, want %v", got, tc.wantRetryAfter)
			}
			if ct := rec.Header().Get("Content-Type"); ct != "application/problem+json" {
				t.Errorf("Content-Type = %q, want application/problem+json", ct)
			}
			if next.reached {
				t.Error("a simulated failure reached the real handler")
			}
		})
	}
}

func TestMiddleware_RegularRequestsPassThrough(t *testing.T) {
	for _, target := range []string{"/products/PRD-001?market=MX", "/health"} {
		next := &okHandler{}

		faults.Middleware(next, time.Second).ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, target, nil))

		if !next.reached {
			t.Errorf("%s did not reach the real handler", target)
		}
	}
}

func TestMiddleware_SlowRequestStopsWhenClientCancels(t *testing.T) {
	next := &okHandler{}
	ctx, cancel := context.WithTimeout(context.Background(), 50*time.Millisecond)
	defer cancel()
	req := httptest.NewRequest(http.MethodGet, "/products/"+faults.IDSlow+"?market=MX", nil).WithContext(ctx)

	rec := httptest.NewRecorder()
	start := time.Now()
	faults.Middleware(next, time.Minute).ServeHTTP(rec, req)

	if elapsed := time.Since(start); elapsed > 2*time.Second {
		t.Errorf("slow request kept running %v after the client cancelled", elapsed)
	}
	if rec.Code != http.StatusServiceUnavailable {
		t.Errorf("status = %d, want 503 for an interrupted request", rec.Code)
	}
	if next.reached {
		t.Error("a cancelled slow request reached the real handler")
	}
}

func TestMiddleware_SlowRequestAnswersAfterDelay(t *testing.T) {
	next := &okHandler{}

	faults.Middleware(next, 10*time.Millisecond).ServeHTTP(httptest.NewRecorder(),
		httptest.NewRequest(http.MethodGet, "/products/"+faults.IDSlow+"?market=MX", nil))

	if !next.reached {
		t.Error("slow request never reached the real handler")
	}
}
