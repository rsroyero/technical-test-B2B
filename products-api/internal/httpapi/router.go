package httpapi

import (
	"log/slog"
	"net/http"
)

func NewRouter(finder ProductFinder, health *Health, logger *slog.Logger) http.Handler {
	products := productsHandler{finder: finder, logger: logger}

	mux := http.NewServeMux()
	mux.HandleFunc("GET /products/{productId}", products.getProduct)
	mux.Handle("GET /health", health)
	return mux
}
