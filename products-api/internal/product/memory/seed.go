package memory

import "products-api/internal/product"

// Seed is the sample catalog: 11 products across MX, CO and PE. It covers every case order-processor
// needs: active and discontinued products, the three tax categories, the same product in two markets
// (PRD-001 in MX and CO) and a product missing from a market (PRD-001 is not offered in PE).
func Seed() []Entry {
	return []Entry{
		// Mexico. PRD-001 and PRD-008 are the products of the example in the assignment.
		{product.MarketMX, product.Product{ID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET", Status: product.StatusActive, TaxCategory: product.TaxStandard}},
		{product.MarketMX, product.Product{ID: "PRD-002", Name: "Agua 1 L", SKU: "AGU-1L-PET", Status: product.StatusActive, TaxCategory: product.TaxExempt}},
		{product.MarketMX, product.Product{ID: "PRD-003", Name: "Leche 1 L", SKU: "LEC-1L-TET", Status: product.StatusActive, TaxCategory: product.TaxReduced}},
		{product.MarketMX, product.Product{ID: "PRD-008", Name: "Jugo 1 L", SKU: "JUG-1L-TET", Status: product.StatusActive, TaxCategory: product.TaxStandard}},
		{product.MarketMX, product.Product{ID: "PRD-009", Name: "Refresco 2 L", SKU: "REF-2L-PET", Status: product.StatusDiscontinued, TaxCategory: product.TaxStandard}},

		// Colombia. PRD-104 is the discontinued product of the rejected-order example.
		{product.MarketCO, product.Product{ID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET", Status: product.StatusActive, TaxCategory: product.TaxStandard}},
		{product.MarketCO, product.Product{ID: "PRD-101", Name: "Café 500 g", SKU: "CAF-500-BOL", Status: product.StatusActive, TaxCategory: product.TaxReduced}},
		{product.MarketCO, product.Product{ID: "PRD-102", Name: "Arroz 1 kg", SKU: "ARR-1KG-BOL", Status: product.StatusActive, TaxCategory: product.TaxExempt}},
		{product.MarketCO, product.Product{ID: "PRD-104", Name: "Galletas 200 g", SKU: "GAL-200-PAQ", Status: product.StatusDiscontinued, TaxCategory: product.TaxStandard}},

		// Peru.
		{product.MarketPE, product.Product{ID: "PRD-201", Name: "Quinua 500 g", SKU: "QUI-500-BOL", Status: product.StatusActive, TaxCategory: product.TaxReduced}},
		{product.MarketPE, product.Product{ID: "PRD-202", Name: "Aceite 1 L", SKU: "ACE-1L-PET", Status: product.StatusActive, TaxCategory: product.TaxStandard}},
		{product.MarketPE, product.Product{ID: "PRD-203", Name: "Pan de molde 500 g", SKU: "PAN-500-BOL", Status: product.StatusActive, TaxCategory: product.TaxExempt}},
	}
}
