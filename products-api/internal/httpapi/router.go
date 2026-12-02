// Package httpapi is the HTTP transport of products-api: routes, parameter handling, error
// responses and cross-cutting middleware. Catalog rules live in the product package.
package httpapi

import (
	"log/slog"
	"net/http"
)

// NewRouter maps the routes of the contract (api/openapi.yaml) to their handlers.
func NewRouter(finder ProductFinder, health *Health, logger *slog.Logger) http.Handler {
	products := productsHandler{finder: finder, logger: logger}

	mux := http.NewServeMux()
	mux.HandleFunc("GET /products/{productId}", products.getProduct)
	mux.Handle("GET /health", health)
	return mux
}
