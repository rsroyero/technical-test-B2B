package com.b2b.orders.application.port;

public final class PublicationFailedException extends Exception {

    private static final long serialVersionUID = 1L;

    public PublicationFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
