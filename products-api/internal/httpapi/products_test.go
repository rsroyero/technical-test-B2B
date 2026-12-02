package httpapi_test

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"maps"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"products-api/internal/httpapi"
	"products-api/internal/product"
	"products-api/internal/product/memory"
)

var discardLogger = slog.New(slog.NewTextHandler(io.Discard, nil))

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
	if !maps.Equal(got, want) {
		t.Errorf("body = %v, want exactly %v", got, want)
	}
}

func TestGetProduct_Errors(t *testing.T) {
	tests := []struct {
		name         string
		target       string
		wantStatus   int
		wantCode     string
		wantInvalid  []string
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
			problem := decode[httpapi.Problem](t, rec)
			if problem.Type != "about:blank" || problem.Status != tc.wantStatus || problem.Code != tc.wantCode || problem.Title == "" {
				t.Errorf("problem = %+v, want type about:blank, status %d, code %s and a title", problem, tc.wantStatus, tc.wantCode)
			}
			if tc.wantInstance != "" && problem.Instance != tc.wantInstance {
				t.Errorf("instance = %q, want %q", problem.Instance, tc.wantInstance)
			}
			if len(problem.Errors) != len(tc.wantInvalid) {
				t.Fatalf("errors = %+v, want parameters %v", problem.Errors, tc.wantInvalid)
			}
			for i, param := range tc.wantInvalid {
				if problem.Errors[i].Parameter != param || problem.Errors[i].Message == "" {
					t.Errorf("errors[%d] = %+v, want parameter %q with a message", i, problem.Errors[i], param)
				}
			}
		})
	}
}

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
	if problem := decode[httpapi.Problem](t, rec); problem.Code != "INTERNAL_ERROR" {
		t.Errorf("code = %q, want INTERNAL_ERROR", problem.Code)
	}
}

func TestGetProduct_InterruptedLookupAnswersServiceUnavailable(t *testing.T) {
	h := httpapi.NewRouter(failingFinder{err: context.DeadlineExceeded}, &httpapi.Health{}, discardLogger)

	rec := get(t, h, "/products/PRD-001?market=MX")

	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("status = %d, want 503", rec.Code)
	}
}
