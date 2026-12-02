package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.ErrorCategory;

public final class DeadLetterException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCategory category;
    private final int attempts;

    public DeadLetterException(ErrorCategory category, String cause, int attempts) {
        super(cause);
        this.category = category;
        this.attempts = attempts;
    }

    public ErrorCategory category() {
        return category;
    }

    public int attempts() {
        return attempts;
    }
}
