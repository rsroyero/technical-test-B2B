package com.b2b.orders.application.port;

public final class CatalogUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient CatalogFailure failure;

    public CatalogUnavailableException(CatalogFailure failure) {
        super(failure.cause());
        this.failure = failure;
    }

    public CatalogFailure failure() {
        return failure;
    }
}
