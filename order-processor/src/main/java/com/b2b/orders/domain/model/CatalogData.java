package com.b2b.orders.domain.model;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

// A product of the order that is missing from `products` is not offered in the order's market.
public record CatalogData(Optional<ClientSnapshot> client, Map<String, ProductSnapshot> products) {

    public CatalogData {
        Objects.requireNonNull(client, "client");
        products = Map.copyOf(products);
    }

    public Optional<ProductSnapshot> product(String productId) {
        return Optional.ofNullable(products.get(productId));
    }
}
