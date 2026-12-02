package com.b2b.orders.domain.validation;

import java.math.BigDecimal;
import java.util.List;

// Numbers are BigDecimal so that a quantity like 1.5 reaches the validator instead of being truncated while parsing.
public record OrderSubmission(
        String eventId,
        BigDecimal eventVersion,
        String occurredAt,
        String orderId,
        String market,
        String currency,
        String clientId,
        String channel,
        List<Item> items) {

    public record Item(String productId, BigDecimal quantity, BigDecimal unitPrice) {
    }
}
