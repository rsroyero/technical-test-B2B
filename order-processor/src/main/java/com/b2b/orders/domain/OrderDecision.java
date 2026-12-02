package com.b2b.orders.domain;

import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.pricing.PricedOrder;

public sealed interface OrderDecision {

    record Approved(ClientSnapshot client, PricedOrder pricing) implements OrderDecision {
    }

    record Rejected(RejectionReason reason) implements OrderDecision {
    }
}
