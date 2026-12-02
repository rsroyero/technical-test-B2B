package httpapi_test

import (
	"net/http"
	"strings"
	"testing"

	"products-api/internal/httpapi"
)

func TestWithObservability_PanicBecomesInternalErrorWithoutDetails(t *testing.T) {
	panicking := http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		panic("nil map write in pricing module")
	})

	rec := get(t, httpapi.WithObservability(panicking, discardLogger), "/products/PRD-001?market=MX")

	if rec.Code != http.StatusInternalServerError {
		t.Fatalf("status = %d, want 500", rec.Code)
	}
	if body := rec.Body.String(); strings.Contains(body, "nil map") || strings.Contains(body, "goroutine") {
		t.Errorf("response leaks internal details: %s", body)
	}
	if p := decode[httpapi.Problem](t, rec); p.Code != "INTERNAL_ERROR" {
		t.Errorf("code = %q, want INTERNAL_ERROR", p.Code)
	}
}
