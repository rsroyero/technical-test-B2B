package memory_test

import (
	"context"
	"errors"
	"regexp"
	"testing"

	"products-api/internal/product"
	"products-api/internal/product/memory"
)

func TestFindInMarket(t *testing.T) {
	repo := memory.NewSeeded()

	tests := []struct {
		name    string
		id      string
		market  product.Market
		wantErr error
		wantSKU string
	}{
		{name: "product offered in the market", id: "PRD-001", market: product.MarketMX, wantSKU: "BEB-600-PET"},
		{name: "same product in another market", id: "PRD-001", market: product.MarketCO, wantSKU: "BEB-600-PET"},
		{name: "product not offered in the market", id: "PRD-001", market: product.MarketPE, wantErr: product.ErrNotFound},
		{name: "unknown product", id: "PRD-999", market: product.MarketMX, wantErr: product.ErrNotFound},
		{name: "discontinued product is still found", id: "PRD-104", market: product.MarketCO, wantSKU: "GAL-200-PAQ"},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			got, err := repo.FindInMarket(context.Background(), tc.id, tc.market)

			if !errors.Is(err, tc.wantErr) {
				t.Fatalf("got error %v, want %v", err, tc.wantErr)
			}
			if got.SKU != tc.wantSKU {
				t.Errorf("got SKU %q, want %q", got.SKU, tc.wantSKU)
			}
		})
	}
}

func TestFindInMarket_RespectsCancelledContext(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	_, err := memory.NewSeeded().FindInMarket(ctx, "PRD-001", product.MarketMX)

	if !errors.Is(err, context.Canceled) {
		t.Fatalf("got error %v, want context.Canceled", err)
	}
}

// The assignment requires at least 10 sample products spread across the three markets.
func TestSeed_MeetsAssignmentRequirements(t *testing.T) {
	validID := regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$`)
	distinct := map[string]bool{}
	markets := map[product.Market]bool{}
	categories := map[product.TaxCategory]bool{}
	statuses := map[product.Status]bool{}

	for _, e := range memory.Seed() {
		if !validID.MatchString(e.Product.ID) {
			t.Errorf("seed product id %q does not follow the id format", e.Product.ID)
		}
		distinct[e.Product.ID] = true
		markets[e.Market] = true
		categories[e.Product.TaxCategory] = true
		statuses[e.Product.Status] = true
	}

	if len(distinct) < 10 {
		t.Errorf("got %d distinct products, want at least 10", len(distinct))
	}
	for _, m := range []product.Market{product.MarketMX, product.MarketCO, product.MarketPE} {
		if !markets[m] {
			t.Errorf("no product offered in market %s", m)
		}
	}
	if len(categories) != 3 {
		t.Errorf("seed covers %d tax categories, want all 3", len(categories))
	}
	if len(statuses) != 2 {
		t.Errorf("seed covers %d statuses, want ACTIVE and DISCONTINUED", len(statuses))
	}
}
