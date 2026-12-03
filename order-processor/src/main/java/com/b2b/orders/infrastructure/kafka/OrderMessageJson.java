package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.ErrorCategory;
import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.Violation;
import com.b2b.orders.domain.pricing.Totals;
import com.b2b.orders.domain.validation.OrderSubmission;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public final class OrderMessageJson {

    // Strict on types: "quantity": "24" or "orderId": 123 break the contract and must not be silently converted.
    static final JsonMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .withCoercionConfig(LogicalType.Float, config -> config
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail))
            .withCoercionConfig(LogicalType.Integer, config -> config
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail))
            .build();

    public OrderSubmission readOrderCreated(byte[] value) {
        JsonNode tree = readTree(value)
                .orElseThrow(() -> new DeadLetterException(ErrorCategory.DESERIALIZATION, "message is not valid JSON", 1));
        if (!tree.isObject()) {
            throw new DeadLetterException(ErrorCategory.VALIDATION, "Invalid order: message must be a JSON object", 1);
        }
        try {
            return MAPPER.treeToValue(tree, OrderSubmission.class);
        } catch (JsonProcessingException e) {
            throw new DeadLetterException(ErrorCategory.VALIDATION,
                    "Invalid order: [" + pathOf(e) + ": has the wrong JSON type]", 1);
        }
    }

    public Optional<String> textField(byte[] value, String field) {
        return readTree(value).map(tree -> tree.path(field)).filter(JsonNode::isTextual).map(JsonNode::textValue);
    }

    public byte[] writeOrderProcessed(OrderProcessedEvent event) {
        try {
            return MAPPER.writeValueAsBytes(OrderProcessedMessage.of(event));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not serialize event " + event.eventId(), e);
        }
    }

    private static Optional<JsonNode> readTree(byte[] value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(MAPPER.readTree(value)).filter(tree -> !tree.isMissingNode());
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static String pathOf(JsonProcessingException e) {
        if (!(e instanceof JsonMappingException mapping) || mapping.getPath().isEmpty()) {
            return "message";
        }
        return mapping.getPath().stream()
                .map(reference -> reference.getFieldName() != null
                        ? "." + reference.getFieldName()
                        : "[" + reference.getIndex() + "]")
                .collect(Collectors.joining())
                .substring(1);
    }

    record OrderProcessedMessage(
            String eventId,
            long eventVersion,
            Instant occurredAt,
            String sourceEventId,
            String orderId,
            String clientId,
            String status,
            String market,
            String currency,
            TotalsMessage totals,
            ReasonMessage reason) {

        static OrderProcessedMessage of(OrderProcessedEvent event) {
            return new OrderProcessedMessage(
                    event.eventId(),
                    event.eventVersion(),
                    event.occurredAt(),
                    event.sourceEventId(),
                    event.orderId(),
                    event.clientId(),
                    event.status().name(),
                    event.market().name(),
                    event.currency().name(),
                    event.totals() == null ? null : TotalsMessage.of(event.totals()),
                    event.reason() == null ? null : ReasonMessage.of(event.reason()));
        }
    }

    record TotalsMessage(BigDecimal grossSubtotal, BigDecimal discount, BigDecimal netSubtotal, BigDecimal tax,
            BigDecimal grandTotal) {

        static TotalsMessage of(Totals totals) {
            return new TotalsMessage(totals.grossSubtotal().amount(), totals.discount().amount(),
                    totals.netSubtotal().amount(), totals.tax().amount(), totals.grandTotal().amount());
        }
    }

    record ReasonMessage(String message, List<ViolationMessage> violations) {

        static ReasonMessage of(RejectionReason reason) {
            return new ReasonMessage(reason.message(), reason.violations().stream().map(ViolationMessage::of).toList());
        }
    }

    record ViolationMessage(String code, @JsonInclude(JsonInclude.Include.NON_NULL) String productId, String message) {

        static ViolationMessage of(Violation violation) {
            return new ViolationMessage(violation.code().name(), violation.productId(), violation.message());
        }
    }
}
