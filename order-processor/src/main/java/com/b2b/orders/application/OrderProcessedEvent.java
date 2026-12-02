package com.b2b.orders.application;

import com.b2b.orders.domain.OrderDecision;
import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.pricing.Totals;
import java.time.Instant;

public record OrderProcessedEvent(
        String eventId,
        long eventVersion,
        Instant occurredAt,
        String sourceEventId,
        String orderId,
        String clientId,
        OrderStatus status,
        Market market,
        Currency currency,
        Totals totals,
        RejectionReason reason) {

    public static OrderProcessedEvent of(Order order, OrderDecision decision, Instant occurredAt) {
        Totals totals = decision instanceof OrderDecision.Approved approved ? approved.pricing().totals() : null;
        RejectionReason reason = decision instanceof OrderDecision.Rejected rejected ? rejected.reason() : null;
        OrderStatus status = totals != null ? OrderStatus.APPROVED : OrderStatus.REJECTED;
        return new OrderProcessedEvent(
                ProcessedEventId.from(order.eventId()), order.eventVersion(), occurredAt, order.eventId(),
                order.orderId(), order.clientId(), status, order.market(), order.currency(), totals, reason);
    }
}
