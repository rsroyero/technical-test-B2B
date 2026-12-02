package com.b2b.orders.domain.model;

import java.util.Objects;

public record ProductSnapshot(
        String productId,
        String name,
        String sku,
        Status status,
        TaxCategory taxCategory) {

    public enum Status { ACTIVE, DISCONTINUED }

    public enum TaxCategory { STANDARD, REDUCED, EXEMPT }

    public ProductSnapshot {
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(sku, "sku");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(taxCategory, "taxCategory");
    }
}
