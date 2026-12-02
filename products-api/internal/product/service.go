package product

import (
	"context"
	"fmt"
	"strings"
)

// Repository is where products are stored. The service depends on this interface, so the
// in-memory implementation can be replaced by a database without touching the catalog rules.
type Repository interface {
	FindInMarket(ctx context.Context, id string, market Market) (Product, error)
}

// Field names of a lookup, used to report which input is invalid.
const (
	FieldProductID = "productId"
	FieldMarket    = "market"
)

// Violation describes one invalid input of a lookup.
type Violation struct {
	Field   string
	Message string
}

// InvalidQueryError reports every invalid input of a lookup at once, so the caller can fix all of
// them in a single attempt.
type InvalidQueryError struct {
	Violations []Violation
}

func (e *InvalidQueryError) Error() string {
	parts := make([]string, len(e.Violations))
	for i, v := range e.Violations {
		parts[i] = v.Field + ": " + v.Message
	}
	return "invalid product query: " + strings.Join(parts, "; ")
}

// Service answers whether a product can be sold in a market.
type Service struct {
	repo Repository
}

func NewService(repo Repository) *Service {
	return &Service{repo: repo}
}

// Find returns the product offered in the given market.
//
// Errors:
//   - *InvalidQueryError when productID or market are invalid;
//   - ErrNotFound when the product is not offered in the market;
//   - the context error when the caller cancelled or ran out of time.
func (s *Service) Find(ctx context.Context, productID, market string) (Product, error) {
	m, err := validate(productID, market)
	if err != nil {
		return Product{}, err
	}
	if err := ctx.Err(); err != nil {
		return Product{}, err
	}

	p, err := s.repo.FindInMarket(ctx, productID, m)
	if err != nil {
		return Product{}, fmt.Errorf("find product %s in market %s: %w", productID, m, err)
	}
	return p, nil
}

func validate(productID, market string) (Market, error) {
	var violations []Violation

	if !isValidID(productID) {
		violations = append(violations, Violation{
			Field:   FieldProductID,
			Message: "must be 1-64 characters: letters, digits, '-' or '_', starting with a letter or digit",
		})
	}

	m, ok := parseMarket(market)
	switch {
	case market == "":
		violations = append(violations, Violation{Field: FieldMarket, Message: "is required"})
	case !ok:
		violations = append(violations, Violation{Field: FieldMarket, Message: "must be one of MX, CO, PE"})
	}

	if len(violations) > 0 {
		return "", &InvalidQueryError{Violations: violations}
	}
	return m, nil
}
