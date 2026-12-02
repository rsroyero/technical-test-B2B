package com.b2b.orders.domain.model;

import java.util.Objects;

public record ClientSnapshot(
        String clientId,
        String name,
        Status status,
        Segment segment,
        TaxRegime taxRegime,
        Market market) {

    public enum Status { ACTIVE, BLOCKED }

    public enum Segment { WHOLESALE, RETAIL }

    public enum TaxRegime { GENERAL, SIMPLIFIED, EXEMPT }

    public ClientSnapshot {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(segment, "segment");
        Objects.requireNonNull(taxRegime, "taxRegime");
        Objects.requireNonNull(market, "market");
    }
}
