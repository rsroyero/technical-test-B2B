package com.b2b.orders.infrastructure.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.lt;
import static com.mongodb.client.model.Filters.or;

import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.application.OrderStatus;
import com.b2b.orders.application.ProcessedOrder;
import com.b2b.orders.application.port.OrderRepository;
import com.b2b.orders.application.port.StoredOrder;
import com.b2b.orders.domain.model.Order;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoOrderRepository implements OrderRepository {

    public static final String COLLECTION = "orders";
    static final int HISTORY_SIZE = 20;

    private final MongoCollection<Document> orders;
    private final Clock clock;

    public MongoOrderRepository(MongoCollection<Document> orders, Clock clock) {
        this.orders = orders;
        this.clock = clock;
    }

    public void createIndexes() {
        orders.createIndex(Indexes.ascending("outbox.createdAt"), new IndexOptions()
                .name("pending_outbox")
                .partialFilterExpression(eq("outbox.status", OrderDocuments.PENDING)));
    }

    @Override
    public Optional<StoredOrder> find(String orderId) {
        Document document = orders.find(eq("_id", orderId))
                .projection(Projections.include("eventId", "eventVersion", "status", "outbox"))
                .first();
        return Optional.ofNullable(document).map(OrderDocuments::toStoredOrder);
    }

    // If the condition fails, the upsert collides with the existing _id: that duplicate key means "no effect".
    @Override
    public SaveResult saveIfNewer(ProcessedOrder processed, Optional<OrderProcessedEvent> outboxEvent) {
        Order order = processed.order();
        Bson filter = and(eq("_id", order.orderId()), or(
                lt("eventVersion", order.eventVersion()),
                and(eq("eventVersion", order.eventVersion()),
                        eq("eventId", order.eventId()),
                        eq("status", OrderStatus.TECHNICAL_FAILURE.name()))));

        Document fields = OrderDocuments.result(processed);
        outboxEvent.ifPresent(event -> fields.append("outbox", OrderDocuments.outbox(event)));
        Document update = new Document("$set", fields)
                .append("$push", new Document("history", new Document("$each", List.of(OrderDocuments.history(processed)))
                        .append("$slice", -HISTORY_SIZE)));

        try {
            orders.updateOne(filter, update, new UpdateOptions().upsert(true));
            return new SaveResult.Saved();
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) {
                throw e;
            }
            return new SaveResult.NotApplied(find(order.orderId())
                    .orElseThrow(() -> new IllegalStateException("Order " + order.orderId() + " disappeared")));
        }
    }

    @Override
    public void markPublished(String orderId, String eventId) {
        orders.updateOne(pendingOutbox(orderId, eventId), Updates.combine(
                Updates.set("outbox.status", OrderDocuments.PUBLISHED),
                Updates.set("outbox.publishedAt", Date.from(clock.instant()))));
    }

    @Override
    public void recordPublishFailure(String orderId, String eventId) {
        orders.updateOne(pendingOutbox(orderId, eventId), Updates.combine(
                Updates.inc("outbox.attempts", 1),
                Updates.set("outbox.lastFailureAt", Date.from(clock.instant()))));
    }

    @Override
    public List<OrderProcessedEvent> findPendingEvents(Instant createdBefore, int limit) {
        return orders.find(and(eq("outbox.status", OrderDocuments.PENDING), lt("outbox.createdAt", Date.from(createdBefore))))
                .projection(Projections.include("outbox"))
                .sort(Sorts.ascending("outbox.createdAt"))
                .limit(limit)
                .map(document -> OrderDocuments.toEvent(document.get("outbox", Document.class)))
                .into(new ArrayList<>());
    }

    // Matching the eventId keeps a newer revision's event from being marked by an older publication.
    private static Bson pendingOutbox(String orderId, String eventId) {
        return and(eq("_id", orderId), eq("outbox.eventId", eventId), eq("outbox.status", OrderDocuments.PENDING));
    }
}
