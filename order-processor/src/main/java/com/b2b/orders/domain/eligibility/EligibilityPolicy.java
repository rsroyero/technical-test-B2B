package com.b2b.orders.domain.eligibility;

import static com.b2b.orders.domain.model.RejectionCode.CLIENT_BLOCKED;
import static com.b2b.orders.domain.model.RejectionCode.CLIENT_MARKET_MISMATCH;
import static com.b2b.orders.domain.model.RejectionCode.CLIENT_NOT_FOUND;
import static com.b2b.orders.domain.model.RejectionCode.PRODUCT_DISCONTINUED;
import static com.b2b.orders.domain.model.RejectionCode.PRODUCT_NOT_FOUND;

import com.b2b.orders.domain.model.CatalogData;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderItem;
import com.b2b.orders.domain.model.ProductSnapshot;
import com.b2b.orders.domain.model.Violation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class EligibilityPolicy {

    public List<Violation> check(Order order, CatalogData catalog) {
        var violations = new ArrayList<Violation>();
        checkClient(order, catalog.client(), violations);
        for (OrderItem item : order.items()) {
            checkProduct(order, item, catalog.product(item.productId()), violations);
        }
        return List.copyOf(violations);
    }

    private static void checkClient(Order order, Optional<ClientSnapshot> found, List<Violation> violations) {
        if (found.isEmpty()) {
            violations.add(Violation.ofOrder(CLIENT_NOT_FOUND, "Client " + order.clientId() + " does not exist"));
            return;
        }
        ClientSnapshot client = found.get();
        if (client.status() != ClientSnapshot.Status.ACTIVE) {
            violations.add(Violation.ofOrder(CLIENT_BLOCKED,
                    "Client " + client.clientId() + " is " + client.status()));
        }
        if (client.market() != order.market()) {
            violations.add(Violation.ofOrder(CLIENT_MARKET_MISMATCH,
                    "Client " + client.clientId() + " belongs to market " + client.market()
                            + ", not to market " + order.market()));
        }
    }

    private static void checkProduct(
            Order order, OrderItem item, Optional<ProductSnapshot> found, List<Violation> violations) {
        String productId = item.productId();
        if (found.isEmpty()) {
            violations.add(Violation.ofProduct(PRODUCT_NOT_FOUND, productId,
                    "Product " + productId + " is not available in market " + order.market()));
        } else if (found.get().status() != ProductSnapshot.Status.ACTIVE) {
            violations.add(Violation.ofProduct(PRODUCT_DISCONTINUED, productId,
                    "Product " + productId + " is " + found.get().status()));
        }
    }
}
