package com.b2b.orders.application;

import com.b2b.orders.application.port.OrderRepository;
import com.b2b.orders.application.port.StoredOrder;
import com.b2b.orders.domain.model.Order;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class InMemoryOrderRepository implements OrderRepository {

    record Entry(ProcessedOrder order, OrderProcessedEvent outbox, boolean published, int publishFailures) {

        Entry withOutboxState(boolean published, int publishFailures) {
            return new Entry(order, outbox, published, publishFailures);
        }
    }

    private final Map<String, Entry> entries = new HashMap<>();
    private Runnable beforeNextSave = () -> { };
    int saves;

    Entry entry(String orderId) {
        return entries.get(orderId);
    }

    void beforeNextSave(Runnable action) {
        beforeNextSave = action;
    }

    @Override
    public Optional<StoredOrder> find(String orderId) {
        return Optional.ofNullable(entries.get(orderId)).map(entry -> new StoredOrder(
                entry.order().order().eventId(),
                entry.order().order().eventVersion(),
                entry.order().status(),
                Optional.ofNullable(entry.outbox()).filter(event -> !entry.published())));
    }

    @Override
    public SaveResult saveIfNewer(ProcessedOrder processed, Optional<OrderProcessedEvent> outboxEvent) {
        Runnable action = beforeNextSave;
        beforeNextSave = () -> { };
        action.run();

        Order order = processed.order();
        Entry current = entries.get(order.orderId());
        if (current != null && !applies(order, current.order())) {
            return new SaveResult.NotApplied(find(order.orderId()).orElseThrow());
        }
        Entry next = outboxEvent
                .map(event -> new Entry(processed, event, false, 0))
                .orElseGet(() -> current == null
                        ? new Entry(processed, null, false, 0)
                        : new Entry(processed, current.outbox(), current.published(), current.publishFailures()));
        entries.put(order.orderId(), next);
        saves++;
        return new SaveResult.Saved();
    }

    private static boolean applies(Order incoming, ProcessedOrder stored) {
        long storedVersion = stored.order().eventVersion();
        return storedVersion < incoming.eventVersion()
                || storedVersion == incoming.eventVersion()
                        && stored.order().eventId().equals(incoming.eventId())
                        && stored.status() == OrderStatus.TECHNICAL_FAILURE;
    }

    @Override
    public void markPublished(String orderId, String eventId) {
        entries.computeIfPresent(orderId, (id, entry) -> isPending(entry, eventId)
                ? entry.withOutboxState(true, entry.publishFailures())
                : entry);
    }

    @Override
    public void recordPublishFailure(String orderId, String eventId) {
        entries.computeIfPresent(orderId, (id, entry) -> isPending(entry, eventId)
                ? entry.withOutboxState(false, entry.publishFailures() + 1)
                : entry);
    }

    @Override
    public List<OrderProcessedEvent> findPendingEvents(Instant createdBefore, int limit) {
        return entries.values().stream()
                .filter(entry -> entry.outbox() != null && !entry.published())
                .map(Entry::outbox)
                .filter(event -> event.occurredAt().isBefore(createdBefore))
                .sorted(Comparator.comparing(OrderProcessedEvent::occurredAt))
                .limit(limit)
                .toList();
    }

    private static boolean isPending(Entry entry, String eventId) {
        return entry.outbox() != null && !entry.published() && entry.outbox().eventId().equals(eventId);
    }
}
