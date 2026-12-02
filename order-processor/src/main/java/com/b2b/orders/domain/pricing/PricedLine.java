package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.Money;
import com.b2b.orders.domain.model.OrderItem;
import com.b2b.orders.domain.model.ProductSnapshot;
import java.math.BigDecimal;

public record PricedLine(
        OrderItem item,
        ProductSnapshot product,
        BigDecimal discountRate,
        BigDecimal taxRate,
        Money grossSubtotal,
        Money discount,
        Money netSubtotal,
        Money tax,
        Money lineTotal) {
}
