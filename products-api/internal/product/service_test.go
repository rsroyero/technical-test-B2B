package product_test

import (
	"context"
	"errors"
	"slices"
	"strings"
	"testing"

	"products-api/internal/product"
)

// stubRepository returns a fixed answer and records whether it was called.
type stubRepository struct {
	product product.Product
	err     error
	called  bool
}

func (s *stubRepository) FindInMarket(_ context.Context, _ string, _ product.Market) (product.Product, error) {
	s.called = true
	return s.product, s.err
}

var bebida = product.Product{
	ID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET",
	Status: product.StatusActive, TaxCategory: product.TaxStandard,
}

func TestServiceFind_ReturnsProductOfferedInMarket(t *testing.T) {
	repo := &stubRepository{product: bebida}

	got, err := product.NewService(repo).Find(context.Background(), "PRD-001", "MX")

	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if got != bebida {
		t.Errorf("got %+v, want %+v", got, bebida)
	}
}

func TestServiceFind_PropagatesNotFound(t *testing.T) {
	repo := &stubRepository{err: product.ErrNotFound}

	_, err := product.NewService(repo).Find(context.Background(), "PRD-999", "MX")

	if !errors.Is(err, product.ErrNotFound) {
		t.Fatalf("got error %v, want ErrNotFound", err)
	}
}

func TestServiceFind_RejectsInvalidInputWithoutQueryingStorage(t *testing.T) {
	tests := []struct {
		name        string
		productID   string
		market      string
		wantInvalid []string // fields reported as invalid, in order
	}{
		{name: "missing market", productID: "PRD-001", market: "", wantInvalid: []string{product.FieldMarket}},
		{name: "unsupported market", productID: "PRD-001", market: "AR", wantInvalid: []string{product.FieldMarket}},
		{name: "market is case sensitive", productID: "PRD-001", market: "mx", wantInvalid: []string{product.FieldMarket}},
		{name: "empty product id", productID: "", market: "MX", wantInvalid: []string{product.FieldProductID}},
		{name: "product id with spaces", productID: "PRD 001", market: "MX", wantInvalid: []string{product.FieldProductID}},
		{name: "product id starting with dash", productID: "-PRD", market: "MX", wantInvalid: []string{product.FieldProductID}},
		{name: "product id longer than 64", productID: strings.Repeat("P", 65), market: "MX", wantInvalid: []string{product.FieldProductID}},
		{name: "both invalid are reported together", productID: "PRD/001", market: "XX", wantInvalid: []string{product.FieldProductID, product.FieldMarket}},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			repo := &stubRepository{product: bebida}

			_, err := product.NewService(repo).Find(context.Background(), tc.productID, tc.market)

			var invalid *product.InvalidQueryError
			if !errors.As(err, &invalid) {
				t.Fatalf("got error %v, want *InvalidQueryError", err)
			}
			if got := fields(invalid.Violations); !slices.Equal(got, tc.wantInvalid) {
				t.Errorf("invalid fields = %v, want %v", got, tc.wantInvalid)
			}
			if repo.called {
				t.Error("storage was queried for an invalid request")
			}
		})
	}
}

func TestServiceFind_AcceptsLongestValidID(t *testing.T) {
	id := strings.Repeat("P", 64)

	_, err := product.NewService(&stubRepository{product: bebida}).Find(context.Background(), id, "PE")

	if err != nil {
		t.Fatalf("unexpected error for a 64-character id: %v", err)
	}
}

func TestServiceFind_StopsWhenCallerCancelled(t *testing.T) {
	repo := &stubRepository{product: bebida}
	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	_, err := product.NewService(repo).Find(ctx, "PRD-001", "MX")

	if !errors.Is(err, context.Canceled) {
		t.Fatalf("got error %v, want context.Canceled", err)
	}
	if repo.called {
		t.Error("storage was queried after the caller cancelled")
	}
}

func fields(vs []product.Violation) []string {
	out := make([]string, len(vs))
	for i, v := range vs {
		out[i] = v.Field
	}
	return out
}
