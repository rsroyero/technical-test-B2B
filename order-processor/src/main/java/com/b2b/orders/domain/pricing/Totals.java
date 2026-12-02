package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.Money;
import java.util.List;

public record Totals(Money grossSubtotal, Money discount, Money netSubtotal, Money tax, Money grandTotal) {

    static final Totals ZERO = new Totals(Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO);

    public static Totals sumOf(List<PricedLine> lines) {
        return lines.stream().map(Totals::of).reduce(ZERO, Totals::plus);
    }

    private static Totals of(PricedLine line) {
        return new Totals(line.grossSubtotal(), line.discount(), line.netSubtotal(), line.tax(), line.lineTotal());
    }

    private Totals plus(Totals other) {
        return new Totals(
                grossSubtotal.plus(other.grossSubtotal),
                discount.plus(other.discount),
                netSubtotal.plus(other.netSubtotal),
                tax.plus(other.tax),
                grandTotal.plus(other.grandTotal));
    }
}
