package com.b2b.orders.application;

public enum ErrorCategory {
    DESERIALIZATION,
    VALIDATION,
    EXTERNAL_TRANSIENT,
    EXTERNAL_PERMANENT,
    VERSION_CONFLICT,
    PERSISTENCE,
    UNEXPECTED
}
