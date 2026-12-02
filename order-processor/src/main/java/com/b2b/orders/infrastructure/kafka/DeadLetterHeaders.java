package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.ErrorCategory;
import com.mongodb.MongoException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.core.NestedExceptionUtils;

public final class DeadLetterHeaders {

    static final int MAX_CAUSE_LENGTH = 512;
    static final String COMPONENT = "order-processor";

    private final OrderMessageJson json;
    private final Clock clock;
    private final int attemptsBeforeGivingUp;

    public DeadLetterHeaders(OrderMessageJson json, Clock clock, int attemptsBeforeGivingUp) {
        this.json = json;
        this.clock = clock;
        this.attemptsBeforeGivingUp = attemptsBeforeGivingUp;
    }

    private record Diagnosis(ErrorCategory category, String cause, int attempts) {
    }

    public Headers of(ConsumerRecord<?, ?> record, Exception exception) {
        Diagnosis diagnosis = diagnose(exception);
        var headers = new RecordHeaders();
        if (record.value() instanceof byte[] value) {
            json.textField(value, "orderId").ifPresent(orderId -> add(headers, "x-order-id", orderId));
            json.textField(value, "eventId").ifPresent(eventId -> add(headers, "x-event-id", eventId));
        }
        add(headers, "x-error-category", diagnosis.category().name());
        add(headers, "x-error-cause", truncate(diagnosis.cause()));
        add(headers, "x-attempts", String.valueOf(diagnosis.attempts()));
        add(headers, "x-failed-at", clock.instant().toString());
        add(headers, "x-component", COMPONENT);
        return headers;
    }

    private Diagnosis diagnose(Exception exception) {
        DeadLetterException deadLetter = findCause(exception, DeadLetterException.class);
        if (deadLetter != null) {
            return new Diagnosis(deadLetter.category(), deadLetter.getMessage(), deadLetter.attempts());
        }
        MongoException mongo = findCause(exception, MongoException.class);
        if (mongo != null) {
            return new Diagnosis(ErrorCategory.PERSISTENCE,
                    "MongoDB unavailable (" + mongo.getClass().getSimpleName() + ")", attemptsBeforeGivingUp);
        }
        Throwable root = NestedExceptionUtils.getMostSpecificCause(exception);
        return new Diagnosis(ErrorCategory.UNEXPECTED,
                root.getClass().getSimpleName() + ": " + root.getMessage(), attemptsBeforeGivingUp);
    }

    private static <T extends Throwable> T findCause(Throwable error, Class<T> type) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return type.cast(cause);
            }
        }
        return null;
    }

    private static String truncate(String cause) {
        return cause.length() <= MAX_CAUSE_LENGTH ? cause : cause.substring(0, MAX_CAUSE_LENGTH);
    }

    private static void add(Headers headers, String name, String value) {
        headers.add(name, value.getBytes(StandardCharsets.UTF_8));
    }
}
