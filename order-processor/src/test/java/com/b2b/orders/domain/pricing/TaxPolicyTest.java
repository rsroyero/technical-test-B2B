package com.b2b.orders.domain.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class TaxPolicyTest {

    private final TaxPolicy policy = new TaxPolicy();

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
        "MX, STANDARD, 0.16", "MX, REDUCED, 0.08", "MX, EXEMPT, 0",
        "CO, STANDARD, 0.19", "CO, REDUCED, 0.05", "CO, EXEMPT, 0",
        "PE, STANDARD, 0.18", "PE, REDUCED, 0.10", "PE, EXEMPT, 0",
    })
    void rateDependsOnMarketAndTaxCategory(Market market, TaxCategory category, BigDecimal expected) {
        assertThat(policy.rateFor(market, category, TaxRegime.GENERAL)).isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @EnumSource(Market.class)
    void exemptClientPaysNoTaxWhateverTheCategory(Market market) {
        for (TaxCategory category : TaxCategory.values()) {
            assertThat(policy.rateFor(market, category, TaxRegime.EXEMPT)).isEqualByComparingTo("0");
        }
    }

    @ParameterizedTest
    @EnumSource(Market.class)
    void simplifiedRegimePaysTheSameAsGeneral(Market market) {
        for (TaxCategory category : TaxCategory.values()) {
            assertThat(policy.rateFor(market, category, TaxRegime.SIMPLIFIED))
                    .isEqualByComparingTo(policy.rateFor(market, category, TaxRegime.GENERAL));
        }
    }
}
