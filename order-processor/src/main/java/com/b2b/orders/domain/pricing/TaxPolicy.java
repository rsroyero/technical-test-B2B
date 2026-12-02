package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

public final class TaxPolicy {

    private static final Map<Market, Map<TaxCategory, BigDecimal>> RATES = new EnumMap<>(Map.of(
            Market.MX, rates("0.16", "0.08"),
            Market.CO, rates("0.19", "0.05"),
            Market.PE, rates("0.18", "0.10")));

    public BigDecimal rateFor(Market market, TaxCategory category, TaxRegime clientRegime) {
        if (clientRegime == TaxRegime.EXEMPT) {
            return BigDecimal.ZERO;
        }
        return RATES.get(market).get(category);
    }

    private static Map<TaxCategory, BigDecimal> rates(String standard, String reduced) {
        return new EnumMap<>(Map.of(
                TaxCategory.STANDARD, new BigDecimal(standard),
                TaxCategory.REDUCED, new BigDecimal(reduced),
                TaxCategory.EXEMPT, BigDecimal.ZERO));
    }
}
