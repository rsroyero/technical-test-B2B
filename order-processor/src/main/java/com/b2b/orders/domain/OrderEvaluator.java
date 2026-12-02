package com.b2b.orders.domain;

import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.model.CatalogData;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.Violation;
import com.b2b.orders.domain.pricing.OrderPricer;
import java.util.List;

public final class OrderEvaluator {

    private final EligibilityPolicy eligibility;
    private final OrderPricer pricer;

    public OrderEvaluator(EligibilityPolicy eligibility, OrderPricer pricer) {
        this.eligibility = eligibility;
        this.pricer = pricer;
    }

    public OrderDecision evaluate(Order order, CatalogData catalog) {
        List<Violation> violations = eligibility.check(order, catalog);
        if (!violations.isEmpty()) {
            return new OrderDecision.Rejected(RejectionReason.of(violations));
        }
        ClientSnapshot client = catalog.client().orElseThrow();
        return new OrderDecision.Approved(client, pricer.price(order, client, catalog));
    }
}
