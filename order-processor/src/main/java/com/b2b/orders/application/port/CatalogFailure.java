package com.b2b.orders.application.port;

import java.util.Objects;

public record CatalogFailure(Kind kind, String cause, int attempts) {

    public enum Kind { TRANSIENT, PERMANENT }

    public CatalogFailure {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cause, "cause");
    }

    public static CatalogFailure transientFailure(String cause, int attempts) {
        return new CatalogFailure(Kind.TRANSIENT, cause, attempts);
    }

    public static CatalogFailure permanentFailure(String cause, int attempts) {
        return new CatalogFailure(Kind.PERMANENT, cause, attempts);
    }
}
