package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.ResponseContractException.oneOf;
import static com.b2b.orders.infrastructure.http.ResponseContractException.requireObject;
import static com.b2b.orders.infrastructure.http.ResponseContractException.text;

import com.b2b.orders.application.port.ProductCatalog;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Optional;
import org.springframework.web.util.UriComponentsBuilder;

public final class ProductsApiClient implements ProductCatalog {

    private final URI baseUrl;
    private final HttpLookup lookup;

    public ProductsApiClient(URI baseUrl, HttpLookup lookup) {
        this.baseUrl = baseUrl;
        this.lookup = lookup;
    }

    @Override
    public Optional<ProductSnapshot> find(String productId, Market market) {
        URI uri = UriComponentsBuilder.fromUri(baseUrl)
                .path("/products/{productId}")
                .queryParam("market", market.name())
                .buildAndExpand(productId)
                .encode()
                .toUri();
        return lookup.get(uri, "PRODUCT_NOT_FOUND", ProductsApiClient::toProduct);
    }

    private static ProductSnapshot toProduct(JsonNode body) {
        requireObject(body);
        return new ProductSnapshot(
                text(body, "productId"),
                text(body, "name"),
                text(body, "sku"),
                oneOf(ProductSnapshot.Status.class, body, "status"),
                oneOf(ProductSnapshot.TaxCategory.class, body, "taxCategory"));
    }
}
