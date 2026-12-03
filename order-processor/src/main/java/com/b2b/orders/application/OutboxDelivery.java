package com.b2b.orders.application;

import com.b2b.orders.application.port.OrderRepository;
import com.b2b.orders.application.port.ProcessedOrderPublisher;
import com.b2b.orders.application.port.PublicationFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class OutboxDelivery {

    private static final Logger log = LoggerFactory.getLogger(OutboxDelivery.class);

    private final ProcessedOrderPublisher publisher;
    private final OrderRepository repository;

    public OutboxDelivery(ProcessedOrderPublisher publisher, OrderRepository repository) {
        this.publisher = publisher;
        this.repository = repository;
    }

    public boolean deliver(OrderProcessedEvent event) {
        try {
            publisher.publish(event);
        } catch (PublicationFailedException e) {
            log.warn("Could not publish event {} of order {}; it stays pending for the outbox relay",
                    event.eventId(), event.orderId(), e);
            repository.recordPublishFailure(event.orderId(), event.eventId());
            return false;
        }
        repository.markPublished(event.orderId(), event.eventId());
        log.info("Event {} of order {} published", event.eventId(), event.orderId());
        return true;
    }
}
