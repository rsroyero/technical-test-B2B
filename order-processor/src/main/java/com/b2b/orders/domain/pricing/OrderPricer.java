package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.CatalogData;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.Money;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderItem;
import com.b2b.orders.domain.model.ProductSnapshot;
import java.math.BigDecimal;
import java.util.List;

public final class OrderPricer {

    private final TaxPolicy taxPolicy;
    private final DiscountPolicy discountPolicy;

    public OrderPricer(TaxPolicy taxPolicy, DiscountPolicy discountPolicy) {
        this.taxPolicy = taxPolicy;
        this.discountPolicy = discountPolicy;
    }

    public PricedOrder price(Order order, ClientSnapshot client, CatalogData catalog) {
        List<PricedLine> lines = order.items().stream()
                .map(item -> priceLine(order, client, item, productOf(item, catalog)))
                .toList();
        return new PricedOrder(lines, Totals.sumOf(lines));
    }

    private PricedLine priceLine(Order order, ClientSnapshot client, OrderItem item, ProductSnapshot product) {
        BigDecimal discountRate = discountPolicy.rateFor(client.segment(), item.quantity());
        BigDecimal taxRate = taxPolicy.rateFor(order.market(), product.taxCategory(), client.taxRegime());

        Money gross = new Money(item.unitPrice().multiply(BigDecimal.valueOf(item.quantity())));
        Money discount = gross.times(discountRate);
        Money net = gross.minus(discount);
        Money tax = net.times(taxRate);
        Money total = net.plus(tax);

        return new PricedLine(item, product, discountRate, taxRate, gross, discount, net, tax, total);
    }

    private static ProductSnapshot productOf(OrderItem item, CatalogData catalog) {
        return catalog.product(item.productId()).orElseThrow(() -> new IllegalStateException(
                "Product " + item.productId() + " is missing: only eligible orders can be priced"));
    }
}
