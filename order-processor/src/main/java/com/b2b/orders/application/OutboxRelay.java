package com.b2b.orders.application;

import com.b2b.orders.application.port.OrderRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

public final class OutboxRelay {

    private final OrderRepository repository;
    private final OutboxDelivery delivery;
    private final Clock clock;
    private final Duration minAge;
    private final int batchSize;

    public OutboxRelay(OrderRepository repository, OutboxDelivery delivery, Clock clock, Duration minAge,
            int batchSize) {
        this.repository = repository;
        this.delivery = delivery;
        this.clock = clock;
        this.minAge = minAge;
        this.batchSize = batchSize;
    }

    public int publishPending() {
        List<OrderProcessedEvent> pending = repository.findPendingEvents(clock.instant().minus(minAge), batchSize);
        int published = 0;
        for (OrderProcessedEvent event : pending) {
            if (!delivery.deliver(event)) {
                break;
            }
            published++;
        }
        return published;
    }
}
