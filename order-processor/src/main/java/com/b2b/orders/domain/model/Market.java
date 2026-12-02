package com.b2b.orders.domain.model;

public enum Market {
    MX(Currency.MXN),
    CO(Currency.COP),
    PE(Currency.PEN);

    private final Currency currency;

    Market(Currency currency) {
        this.currency = currency;
    }

    public Currency currency() {
        return currency;
    }
}
