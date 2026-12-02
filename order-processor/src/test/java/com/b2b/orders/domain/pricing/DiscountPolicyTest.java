package com.b2b.orders.domain.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.domain.model.ClientSnapshot.Segment;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DiscountPolicyTest {

    private final DiscountPolicy policy = new DiscountPolicy();

    @ParameterizedTest(name = "{0} x{1} -> {2}")
    @CsvSource({
        "WHOLESALE, 1,   0",
        "WHOLESALE, 19,  0",
        "WHOLESALE, 20,  0.03",
        "WHOLESALE, 21,  0.03",
        "WHOLESALE, 500, 0.03",
        "RETAIL,    19,  0",
        "RETAIL,    20,  0",
        "RETAIL,    500, 0",
    })
    void wholesaleClientsGetThreePercentFromTwentyUnits(Segment segment, int quantity, BigDecimal expected) {
        assertThat(policy.rateFor(segment, quantity)).isEqualByComparingTo(expected);
    }
}
