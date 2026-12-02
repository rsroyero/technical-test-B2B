package httpapi_test

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"products-api/internal/httpapi"
	"products-api/internal/product"
	"products-api/internal/product/memory"
)

var discardLogger = slog.New(slog.NewTextHandler(io.Discard, nil))

// newServer wires the real catalog and seed data, like production, without fault injection.
func newServer(health *httpapi.Health) http.Handler {
	catalog := product.NewService(memory.NewSeeded())
	return httpapi.WithObservability(httpapi.NewRouter(catalog, health, discardLogger), discardLogger)
}

func get(t *testing.T, h http.Handler, target string) *httptest.ResponseRecorder {
	t.Helper()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, target, nil))
	return rec
}

func decode[T any](t *testing.T, rec *httptest.ResponseRecorder) T {
	t.Helper()
	var body T
	if err := json.NewDecoder(rec.Body).Decode(&body); err != nil {
		t.Fatalf("response body is not valid JSON: %v", err)
	}
	return body
}

func TestGetProduct_Found(t *testing.T) {
	rec := get(t, newServer(&httpapi.Health{}), "/products/PRD-001?market=MX")

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200", rec.Code)
	}
	if ct := rec.Header().Get("Content-Type"); ct != "application/json" {
		t.Errorf("Content-Type = %q, want application/json", ct)
	}
	got := decode[map[string]any](t, rec)
	want := map[string]any{
		"productId":   "PRD-001",
		"name":        "Bebida 600 ml",
		"sku":         "BEB-600-PET",
		"status":      "ACTIVE",
		"taxCategory": "STANDARD",
	}
	if len(got) != len(want) {
		t.Errorf("body has fields %v, want exactly %v", got, want)
	}
	for k, v := range want {
		if got[k] != v {
			t.Errorf("%s = %v, want %v", k, got[k], v)
		}
	}
}

func TestGetProduct_Errors(t *testing.T) {
	tests := []struct {
		name         string
		target       string
		wantStatus   int
		wantCode     string
		wantInvalid  []string // parameters listed in errors[]
		wantInstance string
	}{
		{
			name: "unknown product", target: "/products/PRD-999?market=MX",
			wantStatus: http.StatusNotFound, wantCode: "PRODUCT_NOT_FOUND", wantInstance: "/products/PRD-999?market=MX",
		},
		{
			name: "product not offered in the market", target: "/products/PRD-001?market=PE",
			wantStatus: http.StatusNotFound, wantCode: "PRODUCT_NOT_FOUND", wantInstance: "/products/PRD-001?market=PE",
		},
		{
			name: "missing market", target: "/products/PRD-001",
			wantStatus: http.StatusBadRequest, wantCode: "INVALID_PARAMETER", wantInvalid: []string{"market"},
		},
		{
			name: "unsupported market", target: "/products/PRD-001?market=AR",
			wantStatus: http.StatusBadRequest, wantCode: "INVALID_PARAMETER", wantInvalid: []string{"market"},
		},
		{
			name: "invalid product id", target: "/products/PRD%20001?market=MX",
			wantStatus: http.StatusBadRequest, wantCode: "INVALID_PARAMETER", wantInvalid: []string{"productId"},
		},
		{
			name: "every invalid parameter is reported", target: "/products/PRD%20001?market=AR",
			wantStatus: http.StatusBadRequest, wantCode: "INVALID_PARAMETER", wantInvalid: []string{"productId", "market"},
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			rec := get(t, newServer(&httpapi.Health{}), tc.target)

			if rec.Code != tc.wantStatus {
				t.Fatalf("status = %d, want %d", rec.Code, tc.wantStatus)
			}
			if ct := rec.Header().Get("Content-Type"); ct != "application/problem+json" {
				t.Errorf("Content-Type = %q, want application/problem+json", ct)
			}
			p := decode[httpapi.Problem](t, rec)
			if p.Type != "about:blank" || p.Status != tc.wantStatus || p.Code != tc.wantCode || p.Title == "" {
				t.Errorf("problem = %+v, want type about:blank, status %d, code %s and a title", p, tc.wantStatus, tc.wantCode)
			}
			if tc.wantInstance != "" && p.Instance != tc.wantInstance {
				t.Errorf("instance = %q, want %q", p.Instance, tc.wantInstance)
			}
			if len(p.Errors) != len(tc.wantInvalid) {
				t.Fatalf("errors = %+v, want parameters %v", p.Errors, tc.wantInvalid)
			}
			for i, param := range tc.wantInvalid {
				if p.Errors[i].Parameter != param || p.Errors[i].Message == "" {
					t.Errorf("errors[%d] = %+v, want parameter %q with a message", i, p.Errors[i], param)
				}
			}
		})
	}
}

// failingFinder simulates an unexpected storage failure.
type failingFinder struct{ err error }

func (f failingFinder) Find(context.Context, string, string) (product.Product, error) {
	return product.Product{}, f.err
}

func TestGetProduct_UnexpectedErrorDoesNotLeakDetails(t *testing.T) {
	secret := "connection to db-internal-07:5432 refused"
	h := httpapi.NewRouter(failingFinder{err: errors.New(secret)}, &httpapi.Health{}, discardLogger)

	rec := get(t, h, "/products/PRD-001?market=MX")

	if rec.Code != http.StatusInternalServerError {
		t.Fatalf("status = %d, want 500", rec.Code)
	}
	if body := rec.Body.String(); strings.Contains(body, secret) {
		t.Errorf("response leaks internal details: %s", body)
	}
	if p := decode[httpapi.Problem](t, rec); p.Code != "INTERNAL_ERROR" {
		t.Errorf("code = %q, want INTERNAL_ERROR", p.Code)
	}
}

func TestGetProduct_InterruptedLookupAnswersServiceUnavailable(t *testing.T) {
	h := httpapi.NewRouter(failingFinder{err: context.DeadlineExceeded}, &httpapi.Health{}, discardLogger)

	rec := get(t, h, "/products/PRD-001?market=MX")

	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("status = %d, want 503", rec.Code)
	}
}
