package product

import (
	"context"
	"fmt"
	"strings"
)

type Repository interface {
	FindInMarket(ctx context.Context, id string, market Market) (Product, error)
}

const (
	FieldProductID = "productId"
	FieldMarket    = "market"
)

type Violation struct {
	Field   string
	Message string
}

type InvalidQueryError struct {
	Violations []Violation
}

func (e *InvalidQueryError) Error() string {
	parts := make([]string, len(e.Violations))
	for i, violation := range e.Violations {
		parts[i] = violation.Field + ": " + violation.Message
	}
	return "invalid product query: " + strings.Join(parts, "; ")
}

type Service struct {
	repo Repository
}

func NewService(repo Repository) *Service {
	return &Service{repo: repo}
}

func (s *Service) Find(ctx context.Context, productID, market string) (Product, error) {
	validMarket, err := validateQuery(productID, market)
	if err != nil {
		return Product{}, err
	}
	if err := ctx.Err(); err != nil {
		return Product{}, err
	}

	found, err := s.repo.FindInMarket(ctx, productID, validMarket)
	if err != nil {
		return Product{}, fmt.Errorf("find product %s in market %s: %w", productID, validMarket, err)
	}
	return found, nil
}

func validateQuery(productID, market string) (Market, error) {
	var violations []Violation

	if !isValidID(productID) {
		violations = append(violations, Violation{
			Field:   FieldProductID,
			Message: "must be 1-64 characters: letters, digits, '-' or '_', starting with a letter or digit",
		})
	}

	validMarket, ok := parseMarket(market)
	switch {
	case market == "":
		violations = append(violations, Violation{Field: FieldMarket, Message: "is required"})
	case !ok:
		violations = append(violations, Violation{Field: FieldMarket, Message: "must be one of MX, CO, PE"})
	}

	if len(violations) > 0 {
		return "", &InvalidQueryError{Violations: violations}
	}
	return validMarket, nil
}
