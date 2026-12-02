// Package memory is an in-memory product.Repository. It is read-only after construction, so it is
// safe for concurrent use without locks. Replacing it with a database means writing another
// product.Repository implementation; the product package does not change.
package memory

import (
	"context"

	"products-api/internal/product"
)

// Entry is a product as offered in one market.
type Entry struct {
	Market  product.Market
	Product product.Product
}

type key struct {
	id     string
	market product.Market
}

type Repository struct {
	items map[key]product.Product
}

func New(entries []Entry) *Repository {
	items := make(map[key]product.Product, len(entries))
	for _, e := range entries {
		items[key{id: e.Product.ID, market: e.Market}] = e.Product
	}
	return &Repository{items: items}
}

// NewSeeded returns a repository loaded with the sample catalog.
func NewSeeded() *Repository {
	return New(Seed())
}

func (r *Repository) FindInMarket(ctx context.Context, id string, market product.Market) (product.Product, error) {
	if err := ctx.Err(); err != nil {
		return product.Product{}, err
	}
	p, ok := r.items[key{id: id, market: market}]
	if !ok {
		return product.Product{}, product.ErrNotFound
	}
	return p, nil
}
