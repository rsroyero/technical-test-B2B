package httpapi

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"

	"products-api/internal/product"
)

// ProductFinder is what the HTTP layer needs from the catalog. Declaring it here (on the consumer
// side) keeps the transport decoupled from the concrete service and makes the handler easy to test.
type ProductFinder interface {
	Find(ctx context.Context, productID, market string) (product.Product, error)
}

// productResponse is the wire format of GET /products/{productId} (api/openapi.yaml). It is kept
// separate from product.Product so the contract and the catalog model can evolve independently.
type productResponse struct {
	ProductID   string `json:"productId"`
	Name        string `json:"name"`
	SKU         string `json:"sku"`
	Status      string `json:"status"`
	TaxCategory string `json:"taxCategory"`
}

func toProductResponse(p product.Product) productResponse {
	return productResponse{
		ProductID:   p.ID,
		Name:        p.Name,
		SKU:         p.SKU,
		Status:      string(p.Status),
		TaxCategory: string(p.TaxCategory),
	}
}

type productsHandler struct {
	finder ProductFinder
	logger *slog.Logger
}

func (h productsHandler) getProduct(w http.ResponseWriter, r *http.Request) {
	productID := r.PathValue("productId")
	market := r.URL.Query().Get("market")

	p, err := h.finder.Find(r.Context(), productID, market)
	if err != nil {
		h.writeError(w, r, productID, market, err)
		return
	}
	writeJSON(w, "application/json", http.StatusOK, toProductResponse(p))
}

func (h productsHandler) writeError(w http.ResponseWriter, r *http.Request, productID, market string, err error) {
	var invalid *product.InvalidQueryError

	switch {
	case errors.As(err, &invalid):
		params := make([]ParamError, len(invalid.Violations))
		for i, v := range invalid.Violations {
			params[i] = ParamError{Parameter: v.Field, Message: v.Message}
		}
		WriteProblem(w, r, http.StatusBadRequest, CodeInvalidParameter, "One or more parameters are invalid", params...)

	case errors.Is(err, product.ErrNotFound):
		WriteProblem(w, r, http.StatusNotFound, CodeProductNotFound,
			fmt.Sprintf("Product %s is not available in market %s", productID, market))

	case errors.Is(err, context.Canceled), errors.Is(err, context.DeadlineExceeded):
		// The caller gave up or the request ran out of time. Nobody may be listening, but the
		// response still follows the contract.
		h.logger.WarnContext(r.Context(), "product lookup interrupted", "error", err)
		WriteProblem(w, r, http.StatusServiceUnavailable, CodeServiceUnavailable, "The request was interrupted before completion")

	default:
		h.logger.ErrorContext(r.Context(), "product lookup failed", "error", err)
		WriteProblem(w, r, http.StatusInternalServerError, CodeInternalError, "Unexpected error")
	}
}
