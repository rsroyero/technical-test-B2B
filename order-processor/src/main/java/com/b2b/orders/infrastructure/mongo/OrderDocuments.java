package com.b2b.orders.infrastructure.mongo;

import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.application.OrderStatus;
import com.b2b.orders.application.ProcessedOrder;
import com.b2b.orders.application.port.CatalogFailure;
import com.b2b.orders.application.port.StoredOrder;
import com.b2b.orders.domain.OrderDecision;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Money;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderItem;
import com.b2b.orders.domain.model.RejectionCode;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.Violation;
import com.b2b.orders.domain.pricing.PricedLine;
import com.b2b.orders.domain.pricing.Totals;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.bson.types.Decimal128;

final class OrderDocuments {

    static final String PENDING = "PENDING";
    static final String PUBLISHED = "PUBLISHED";

    private OrderDocuments() {
    }

    static Document result(ProcessedOrder processed) {
        Order order = processed.order();
        Document document = new Document()
                .append("eventId", order.eventId())
                .append("eventVersion", order.eventVersion())
                .append("status", processed.status().name())
                .append("market", order.market().name())
                .append("currency", order.currency().name())
                .append("clientId", order.clientId())
                .append("channel", order.channel())
                .append("occurredAt", date(order.occurredAt()))
                .append("processedAt", date(processed.processedAt()))
                .append("items", order.items().stream().map(OrderDocuments::item).toList())
                .append("client", null)
                .append("lines", null)
                .append("totals", null)
                .append("rejection", null)
                .append("failure", null);

        switch (processed.decision()) {
            case OrderDecision.Approved approved -> document
                    .append("client", client(approved.client()))
                    .append("lines", approved.pricing().lines().stream().map(OrderDocuments::line).toList())
                    .append("totals", totals(approved.pricing().totals()));
            case OrderDecision.Rejected rejected -> document.append("rejection", reason(rejected.reason()));
            case null -> document.append("failure", failure(processed.failure()));
        }
        return document;
    }

    static Document outbox(OrderProcessedEvent event) {
        return new Document()
                .append("eventId", event.eventId())
                .append("status", PENDING)
                .append("attempts", 0)
                .append("createdAt", date(event.occurredAt()))
                .append("event", new Document()
                        .append("eventVersion", event.eventVersion())
                        .append("occurredAt", date(event.occurredAt()))
                        .append("sourceEventId", event.sourceEventId())
                        .append("orderId", event.orderId())
                        .append("clientId", event.clientId())
                        .append("status", event.status().name())
                        .append("market", event.market().name())
                        .append("currency", event.currency().name())
                        .append("totals", event.totals() == null ? null : totals(event.totals()))
                        .append("reason", event.reason() == null ? null : reason(event.reason())));
    }

    static Document history(ProcessedOrder processed) {
        return new Document()
                .append("eventId", processed.order().eventId())
                .append("eventVersion", processed.order().eventVersion())
                .append("status", processed.status().name())
                .append("processedAt", date(processed.processedAt()));
    }

    static StoredOrder toStoredOrder(Document document) {
        Document outbox = document.get("outbox", Document.class);
        Optional<OrderProcessedEvent> pendingEvent = Optional.ofNullable(outbox)
                .filter(candidate -> PENDING.equals(candidate.getString("status")))
                .map(OrderDocuments::toEvent);
        return new StoredOrder(
                document.getString("eventId"),
                document.get("eventVersion", Number.class).longValue(),
                OrderStatus.valueOf(document.getString("status")),
                pendingEvent);
    }

    static OrderProcessedEvent toEvent(Document outbox) {
        Document event = outbox.get("event", Document.class);
        Document totals = event.get("totals", Document.class);
        Document reason = event.get("reason", Document.class);
        return new OrderProcessedEvent(
                outbox.getString("eventId"),
                event.get("eventVersion", Number.class).longValue(),
                event.getDate("occurredAt").toInstant(),
                event.getString("sourceEventId"),
                event.getString("orderId"),
                event.getString("clientId"),
                OrderStatus.valueOf(event.getString("status")),
                Market.valueOf(event.getString("market")),
                Currency.valueOf(event.getString("currency")),
                totals == null ? null : toTotals(totals),
                reason == null ? null : toReason(reason));
    }

    // The received unit price keeps every decimal it came with; Decimal128 is limited to 34 digits.
    private static Document item(OrderItem item) {
        return new Document()
                .append("productId", item.productId())
                .append("quantity", item.quantity())
                .append("unitPrice", item.unitPrice().toPlainString());
    }

    private static Document client(ClientSnapshot client) {
        return new Document()
                .append("clientId", client.clientId())
                .append("name", client.name())
                .append("status", client.status().name())
                .append("segment", client.segment().name())
                .append("taxRegime", client.taxRegime().name())
                .append("market", client.market().name());
    }

    private static Document line(PricedLine line) {
        return new Document()
                .append("productId", line.item().productId())
                .append("name", line.product().name())
                .append("sku", line.product().sku())
                .append("taxCategory", line.product().taxCategory().name())
                .append("quantity", line.item().quantity())
                .append("discountRate", decimal(line.discountRate()))
                .append("taxRate", decimal(line.taxRate()))
                .append("grossSubtotal", decimal(line.grossSubtotal()))
                .append("discount", decimal(line.discount()))
                .append("netSubtotal", decimal(line.netSubtotal()))
                .append("tax", decimal(line.tax()))
                .append("lineTotal", decimal(line.lineTotal()));
    }

    private static Document totals(Totals totals) {
        return new Document()
                .append("grossSubtotal", decimal(totals.grossSubtotal()))
                .append("discount", decimal(totals.discount()))
                .append("netSubtotal", decimal(totals.netSubtotal()))
                .append("tax", decimal(totals.tax()))
                .append("grandTotal", decimal(totals.grandTotal()));
    }

    private static Document reason(RejectionReason reason) {
        return new Document()
                .append("message", reason.message())
                .append("violations", reason.violations().stream()
                        .map(violation -> new Document()
                                .append("code", violation.code().name())
                                .append("productId", violation.productId())
                                .append("message", violation.message()))
                        .toList());
    }

    private static Document failure(CatalogFailure failure) {
        return new Document()
                .append("kind", failure.kind().name())
                .append("cause", failure.cause())
                .append("attempts", failure.attempts());
    }

    private static Totals toTotals(Document totals) {
        return new Totals(
                money(totals, "grossSubtotal"),
                money(totals, "discount"),
                money(totals, "netSubtotal"),
                money(totals, "tax"),
                money(totals, "grandTotal"));
    }

    private static RejectionReason toReason(Document reason) {
        List<Violation> violations = reason.getList("violations", Document.class).stream()
                .map(violation -> new Violation(
                        RejectionCode.valueOf(violation.getString("code")),
                        violation.getString("productId"),
                        violation.getString("message")))
                .toList();
        return new RejectionReason(reason.getString("message"), violations);
    }

    private static Money money(Document document, String field) {
        return new Money(document.get(field, Decimal128.class).bigDecimalValue());
    }

    private static Decimal128 decimal(Money money) {
        return new Decimal128(money.amount());
    }

    private static Decimal128 decimal(BigDecimal value) {
        return new Decimal128(value);
    }

    private static Date date(Instant instant) {
        return instant == null ? null : Date.from(instant);
    }
}
