package com.b2b.orders.domain.model;

import java.util.List;

public record RejectionReason(String message, List<Violation> violations) {

    public RejectionReason {
        violations = List.copyOf(violations);
        if (violations.isEmpty()) {
            throw new IllegalArgumentException("a rejection needs at least one violation");
        }
    }

    public static RejectionReason of(List<Violation> violations) {
        return new RejectionReason("Order rejected: " + violations.size() + " rule violation(s)", violations);
    }
}
