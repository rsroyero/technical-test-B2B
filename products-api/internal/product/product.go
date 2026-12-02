// Package product holds the product catalog rules: what a product is, which markets exist and
// how a product is looked up in a market. It knows nothing about HTTP or storage.
package product

import (
	"errors"
	"regexp"
)

// Market is a country where the platform sells.
type Market string

const (
	MarketMX Market = "MX"
	MarketCO Market = "CO"
	MarketPE Market = "PE"
)

// Status tells whether a product can still be sold.
type Status string

const (
	StatusActive       Status = "ACTIVE"
	StatusDiscontinued Status = "DISCONTINUED"
)

// TaxCategory is the fiscal category of a product. The tax rate itself is decided by the
// consumer (order-processor), not by the catalog.
type TaxCategory string

const (
	TaxStandard TaxCategory = "STANDARD"
	TaxReduced  TaxCategory = "REDUCED"
	TaxExempt   TaxCategory = "EXEMPT"
)

// Product is a product as offered in one market. The same product may have a different status or
// tax category in another market.
type Product struct {
	ID          string
	Name        string
	SKU         string
	Status      Status
	TaxCategory TaxCategory
}

// ErrNotFound means the product does not exist or is not offered in the requested market.
// Both cases are the same for a consumer: the product cannot be sold there.
var ErrNotFound = errors.New("product not found in market")

// idPattern is the platform-wide business identifier format (see docs/contracts.md, D5).
var idPattern = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$`)

func isValidID(id string) bool {
	return idPattern.MatchString(id)
}

func parseMarket(value string) (Market, bool) {
	switch m := Market(value); m {
	case MarketMX, MarketCO, MarketPE:
		return m, true
	default:
		return "", false
	}
}
