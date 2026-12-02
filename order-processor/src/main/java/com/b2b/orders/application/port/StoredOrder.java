package com.b2b.orders.application.port;

import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.application.OrderStatus;
import java.util.Optional;

public record StoredOrder(String eventId, long eventVersion, OrderStatus status, Optional<OrderProcessedEvent> pendingEvent) {
}
