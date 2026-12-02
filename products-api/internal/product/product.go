package product

import (
	"errors"
	"regexp"
)

type Market string

const (
	MarketMX Market = "MX"
	MarketCO Market = "CO"
	MarketPE Market = "PE"
)

type Status string

const (
	StatusActive       Status = "ACTIVE"
	StatusDiscontinued Status = "DISCONTINUED"
)

type TaxCategory string

const (
	TaxStandard TaxCategory = "STANDARD"
	TaxReduced  TaxCategory = "REDUCED"
	TaxExempt   TaxCategory = "EXEMPT"
)

type Product struct {
	ID          string
	Name        string
	SKU         string
	Status      Status
	TaxCategory TaxCategory
}

var ErrNotFound = errors.New("product not found in market")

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
