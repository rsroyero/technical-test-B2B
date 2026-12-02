package com.b2b.orders.infrastructure.http;

import com.fasterxml.jackson.databind.JsonNode;

final class ResponseContractException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ResponseContractException(String message) {
        super(message);
    }

    static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual()) {
            throw new ResponseContractException(field + " is missing or is not a string");
        }
        return value.textValue();
    }

    static <E extends Enum<E>> E oneOf(Class<E> type, JsonNode body, String field) {
        String value = text(body, field);
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return constant;
            }
        }
        throw new ResponseContractException(field + " has an unknown value");
    }

    static void requireObject(JsonNode body) {
        if (!body.isObject()) {
            throw new ResponseContractException("body is not a JSON object");
        }
    }
}
