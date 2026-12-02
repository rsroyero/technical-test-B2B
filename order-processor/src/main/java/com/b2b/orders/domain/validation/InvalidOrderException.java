package com.b2b.orders.domain.validation;

import java.util.List;

public final class InvalidOrderException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient List<ValidationError> errors;

    public InvalidOrderException(List<ValidationError> errors) {
        super("Invalid order: " + errors);
        this.errors = List.copyOf(errors);
    }

    public List<ValidationError> errors() {
        return errors;
    }
}
