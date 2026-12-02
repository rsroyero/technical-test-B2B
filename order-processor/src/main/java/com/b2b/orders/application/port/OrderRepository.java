package com.b2b.orders.application.port;

import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.application.ProcessedOrder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OrderRepository {

    Optional<StoredOrder> find(String orderId);

    SaveResult saveIfNewer(ProcessedOrder order, Optional<OrderProcessedEvent> outboxEvent);

    void markPublished(String orderId, String eventId);

    void recordPublishFailure(String orderId, String eventId);

    List<OrderProcessedEvent> findPendingEvents(Instant createdBefore, int limit);

    sealed interface SaveResult {

        record Saved() implements SaveResult {
        }

        record NotApplied(StoredOrder current) implements SaveResult {
        }
    }
}
