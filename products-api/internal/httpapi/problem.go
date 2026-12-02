package httpapi

import (
	"encoding/json"
	"net/http"
	"strconv"
	"time"
)

// Error codes of the platform convention (docs/contracts.md §3).
const (
	CodeInvalidParameter   = "INVALID_PARAMETER"
	CodeProductNotFound    = "PRODUCT_NOT_FOUND"
	CodeRateLimited        = "RATE_LIMITED"
	CodeInternalError      = "INTERNAL_ERROR"
	CodeServiceUnavailable = "SERVICE_UNAVAILABLE"
)

// Problem is an error body following RFC 9457 (Problem Details for HTTP APIs) plus the platform
// extension members `code` and `errors`.
type Problem struct {
	Type     string       `json:"type"`
	Title    string       `json:"title"`
	Status   int          `json:"status"`
	Detail   string       `json:"detail,omitempty"`
	Instance string       `json:"instance,omitempty"`
	Code     string       `json:"code"`
	Errors   []ParamError `json:"errors,omitempty"`
}

// ParamError describes one invalid request parameter.
type ParamError struct {
	Parameter string `json:"parameter"`
	Message   string `json:"message"`
}

// WriteProblem writes an application/problem+json response. Detail must be safe to show to a
// client: never pass internal error messages here.
func WriteProblem(w http.ResponseWriter, r *http.Request, status int, code, detail string, errs ...ParamError) {
	writeJSON(w, "application/problem+json", status, Problem{
		Type:     "about:blank",
		Title:    http.StatusText(status),
		Status:   status,
		Detail:   detail,
		Instance: r.URL.RequestURI(),
		Code:     code,
		Errors:   errs,
	})
}

// SetRetryAfter tells the client how long to wait before retrying (used with 429 and 503).
func SetRetryAfter(w http.ResponseWriter, d time.Duration) {
	w.Header().Set("Retry-After", strconv.Itoa(int(d.Seconds())))
}

func writeJSON(w http.ResponseWriter, contentType string, status int, body any) {
	w.Header().Set("Content-Type", contentType)
	w.WriteHeader(status)
	// The status line is already sent: an encoding error can only be a broken connection, and
	// there is nothing useful left to tell the client.
	_ = json.NewEncoder(w).Encode(body)
}
