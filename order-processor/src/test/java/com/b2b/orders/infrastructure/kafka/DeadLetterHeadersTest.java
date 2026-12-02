package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.ErrorCategory;
import com.mongodb.MongoTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ListenerExecutionFailedException;

class DeadLetterHeadersTest {

    private final DeadLetterHeaders deadLetterHeaders = new DeadLetterHeaders(new OrderMessageJson(),
            Clock.fixed(Instant.parse("2026-09-18T15:42:12Z"), ZoneOffset.UTC), 5);

    private static ConsumerRecord<String, byte[]> record(String value) {
        return new ConsumerRecord<>("orders.created.v1", 0, 42L, "ORD-1", value.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> asMap(Headers headers) {
        Map<String, String> values = new HashMap<>();
        for (Header header : headers) {
            values.put(header.key(), new String(header.value(), StandardCharsets.UTF_8));
        }
        return values;
    }

    private static Exception thrownByTheListener(Exception cause) {
        return new ListenerExecutionFailedException("Listener failed", cause);
    }

    @Test
    void describesAnOrderTheListenerSentToTheDeadLetterTopic() {
        var exception = thrownByTheListener(
                new DeadLetterException(ErrorCategory.EXTERNAL_TRANSIENT, "products-api responded 503 (3 attempts)", 3));

        Map<String, String> headers = asMap(deadLetterHeaders.of(
                record("{\"orderId\":\"ORD-1\",\"eventId\":\"EVT-1\"}"), exception));

        assertThat(headers).containsExactlyInAnyOrderEntriesOf(Map.of(
                "x-order-id", "ORD-1",
                "x-event-id", "EVT-1",
                "x-error-category", "EXTERNAL_TRANSIENT",
                "x-error-cause", "products-api responded 503 (3 attempts)",
                "x-attempts", "3",
                "x-failed-at", "2026-09-18T15:42:12Z",
                "x-component", "order-processor"));
    }

    @Test
    void databaseErrorsAreReportedAsPersistenceAfterEveryAttempt() {
        var exception = thrownByTheListener(new MongoTimeoutException("Timed out after 5000 ms, servers=[mongo:27017]"));

        Map<String, String> headers = asMap(deadLetterHeaders.of(record("{}"), exception));

        assertThat(headers)
                .containsEntry("x-error-category", "PERSISTENCE")
                .containsEntry("x-error-cause", "MongoDB unavailable (MongoTimeoutException)")
                .containsEntry("x-attempts", "5");
    }

    @Test
    void anyOtherErrorIsReportedAsUnexpected() {
        var exception = thrownByTheListener(new IllegalStateException("Order ORD-1 changed while it was being saved"));

        assertThat(asMap(deadLetterHeaders.of(record("{}"), exception)))
                .containsEntry("x-error-category", "UNEXPECTED")
                .containsEntry("x-error-cause", "IllegalStateException: Order ORD-1 changed while it was being saved");
    }

    @Test
    void unreadableMessageHasNoIdentifiers() {
        var exception = thrownByTheListener(
                new DeadLetterException(ErrorCategory.DESERIALIZATION, "message is not valid JSON", 1));

        assertThat(asMap(deadLetterHeaders.of(record("{oops"), exception)))
                .doesNotContainKeys("x-order-id", "x-event-id")
                .containsEntry("x-error-category", "DESERIALIZATION");
    }

    @Test
    void longCausesAreTruncated() {
        var exception = thrownByTheListener(new DeadLetterException(ErrorCategory.VALIDATION, "x".repeat(2000), 1));

        assertThat(asMap(deadLetterHeaders.of(record("{}"), exception)).get("x-error-cause"))
                .hasSize(DeadLetterHeaders.MAX_CAUSE_LENGTH);
    }
}
