package com.b2b.orders.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record Order(
        String eventId,
        long eventVersion,
        Instant occurredAt,
        String orderId,
        Market market,
        String clientId,
        String channel,
        List<OrderItem> items) {

    public Order {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(market, "market");
        Objects.requireNonNull(clientId, "clientId");
        items = List.copyOf(items);
        if (eventVersion < 1) {
            throw new IllegalArgumentException("eventVersion must be at least 1");
        }
        if (items.isEmpty()) {
            throw new IllegalArgumentException("an order needs at least one item");
        }
    }

    public Currency currency() {
        return market.currency();
    }
}
