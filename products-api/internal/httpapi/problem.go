package httpapi

import (
	"encoding/json"
	"net/http"
	"strconv"
	"time"
)

const (
	CodeInvalidParameter   = "INVALID_PARAMETER"
	CodeProductNotFound    = "PRODUCT_NOT_FOUND"
	CodeRateLimited        = "RATE_LIMITED"
	CodeInternalError      = "INTERNAL_ERROR"
	CodeServiceUnavailable = "SERVICE_UNAVAILABLE"
)

const (
	contentTypeJSON    = "application/json"
	contentTypeProblem = "application/problem+json"
)

type Problem struct {
	Type     string       `json:"type"`
	Title    string       `json:"title"`
	Status   int          `json:"status"`
	Detail   string       `json:"detail,omitempty"`
	Instance string       `json:"instance,omitempty"`
	Code     string       `json:"code"`
	Errors   []ParamError `json:"errors,omitempty"`
}

type ParamError struct {
	Parameter string `json:"parameter"`
	Message   string `json:"message"`
}

func WriteProblem(w http.ResponseWriter, r *http.Request, status int, code, detail string, errs ...ParamError) {
	writeJSON(w, contentTypeProblem, status, Problem{
		Type:     "about:blank",
		Title:    http.StatusText(status),
		Status:   status,
		Detail:   detail,
		Instance: r.URL.RequestURI(),
		Code:     code,
		Errors:   errs,
	})
}

func SetRetryAfter(w http.ResponseWriter, wait time.Duration) {
	w.Header().Set("Retry-After", strconv.Itoa(int(wait.Seconds())))
}

func writeJSON(w http.ResponseWriter, contentType string, status int, body any) {
	w.Header().Set("Content-Type", contentType)
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(body)
}
