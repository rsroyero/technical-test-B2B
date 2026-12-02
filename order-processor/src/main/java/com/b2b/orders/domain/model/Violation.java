package com.b2b.orders.domain.model;

import java.util.Objects;

public record Violation(RejectionCode code, String productId, String message) {

    public Violation {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
    }

    public static Violation ofOrder(RejectionCode code, String message) {
        return new Violation(code, null, message);
    }

    public static Violation ofProduct(RejectionCode code, String productId, String message) {
        return new Violation(code, Objects.requireNonNull(productId, "productId"), message);
    }
}
