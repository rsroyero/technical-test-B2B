package memory

import (
	"context"

	"products-api/internal/product"
)

type Entry struct {
	Market  product.Market
	Product product.Product
}

type offerKey struct {
	productID string
	market    product.Market
}

type Repository struct {
	offers map[offerKey]product.Product
}

func New(entries []Entry) *Repository {
	offers := make(map[offerKey]product.Product, len(entries))
	for _, entry := range entries {
		offers[offerKey{productID: entry.Product.ID, market: entry.Market}] = entry.Product
	}
	return &Repository{offers: offers}
}

func NewSeeded() *Repository {
	return New(Seed())
}

func (r *Repository) FindInMarket(ctx context.Context, id string, market product.Market) (product.Product, error) {
	if err := ctx.Err(); err != nil {
		return product.Product{}, err
	}
	found, ok := r.offers[offerKey{productID: id, market: market}]
	if !ok {
		return product.Product{}, product.ErrNotFound
	}
	return found, nil
}
