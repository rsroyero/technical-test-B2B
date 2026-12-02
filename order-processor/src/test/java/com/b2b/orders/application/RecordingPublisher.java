package com.b2b.orders.application;

import com.b2b.orders.application.port.ProcessedOrderPublisher;
import com.b2b.orders.application.port.PublicationFailedException;
import java.util.ArrayList;
import java.util.List;

final class RecordingPublisher implements ProcessedOrderPublisher {

    final List<OrderProcessedEvent> published = new ArrayList<>();
    boolean failing;

    @Override
    public void publish(OrderProcessedEvent event) throws PublicationFailedException {
        if (failing) {
            throw new PublicationFailedException("broker unavailable", new RuntimeException("simulated"));
        }
        published.add(event);
    }
}
