package com.b2b.orders.application;

import com.b2b.orders.application.port.CatalogFailure;
import com.b2b.orders.domain.OrderDecision;
import com.b2b.orders.domain.model.Order;
import java.time.Instant;
import java.util.Objects;

public record ProcessedOrder(Order order, Instant processedAt, OrderDecision decision, CatalogFailure failure) {

    public ProcessedOrder {
        Objects.requireNonNull(order, "order");
        Objects.requireNonNull(processedAt, "processedAt");
        if ((decision == null) == (failure == null)) {
            throw new IllegalArgumentException("a processed order has either a decision or a failure");
        }
    }

    public static ProcessedOrder decided(Order order, OrderDecision decision, Instant processedAt) {
        return new ProcessedOrder(order, processedAt, decision, null);
    }

    public static ProcessedOrder failed(Order order, CatalogFailure failure, Instant processedAt) {
        return new ProcessedOrder(order, processedAt, null, failure);
    }

    public OrderStatus status() {
        return switch (decision) {
            case null -> OrderStatus.TECHNICAL_FAILURE;
            case OrderDecision.Approved approved -> OrderStatus.APPROVED;
            case OrderDecision.Rejected rejected -> OrderStatus.REJECTED;
        };
    }
}
