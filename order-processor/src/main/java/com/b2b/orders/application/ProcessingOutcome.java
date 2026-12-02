package com.b2b.orders.application;

public sealed interface ProcessingOutcome {

    record Processed(OrderStatus status) implements ProcessingOutcome {
    }

    record Duplicate() implements ProcessingOutcome {
    }

    record Stale(long currentVersion) implements ProcessingOutcome {
    }

    record DeadLetter(ErrorCategory category, String cause, int attempts) implements ProcessingOutcome {
    }
}
