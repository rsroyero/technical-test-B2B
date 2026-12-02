package httpapi

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"

	"products-api/internal/product"
)

type ProductFinder interface {
	Find(ctx context.Context, productID, market string) (product.Product, error)
}

type productResponse struct {
	ProductID   string `json:"productId"`
	Name        string `json:"name"`
	SKU         string `json:"sku"`
	Status      string `json:"status"`
	TaxCategory string `json:"taxCategory"`
}

func toProductResponse(found product.Product) productResponse {
	return productResponse{
		ProductID:   found.ID,
		Name:        found.Name,
		SKU:         found.SKU,
		Status:      string(found.Status),
		TaxCategory: string(found.TaxCategory),
	}
}

type productsHandler struct {
	finder ProductFinder
	logger *slog.Logger
}

func (h productsHandler) getProduct(w http.ResponseWriter, r *http.Request) {
	productID := r.PathValue("productId")
	market := r.URL.Query().Get("market")

	found, err := h.finder.Find(r.Context(), productID, market)
	if err != nil {
		h.writeError(w, r, productID, market, err)
		return
	}
	writeJSON(w, contentTypeJSON, http.StatusOK, toProductResponse(found))
}

func (h productsHandler) writeError(w http.ResponseWriter, r *http.Request, productID, market string, err error) {
	var invalid *product.InvalidQueryError

	switch {
	case errors.As(err, &invalid):
		WriteProblem(w, r, http.StatusBadRequest, CodeInvalidParameter, "One or more parameters are invalid",
			toParamErrors(invalid.Violations)...)

	case errors.Is(err, product.ErrNotFound):
		WriteProblem(w, r, http.StatusNotFound, CodeProductNotFound,
			fmt.Sprintf("Product %s is not available in market %s", productID, market))

	case errors.Is(err, context.Canceled), errors.Is(err, context.DeadlineExceeded):
		h.logger.WarnContext(r.Context(), "product lookup interrupted", "error", err)
		WriteProblem(w, r, http.StatusServiceUnavailable, CodeServiceUnavailable, "The request was interrupted before completion")

	default:
		h.logger.ErrorContext(r.Context(), "product lookup failed", "error", err)
		WriteProblem(w, r, http.StatusInternalServerError, CodeInternalError, "Unexpected error")
	}
}

func toParamErrors(violations []product.Violation) []ParamError {
	params := make([]ParamError, len(violations))
	for i, violation := range violations {
		params[i] = ParamError{Parameter: violation.Field, Message: violation.Message}
	}
	return params
}
