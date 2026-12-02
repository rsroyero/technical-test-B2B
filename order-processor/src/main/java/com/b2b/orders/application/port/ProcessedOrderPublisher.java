package com.b2b.orders.application.port;

import com.b2b.orders.application.OrderProcessedEvent;

public interface ProcessedOrderPublisher {

    void publish(OrderProcessedEvent event) throws PublicationFailedException;
}
