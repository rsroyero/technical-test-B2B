package com.b2b.orders.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "0.005, 0.01",
        "0.015, 0.02",
        "0.025, 0.03",
        "0.0049, 0.00",
        "2.675, 2.68",
        "-0.005, -0.01",
        "7, 7.00",
    })
    void roundsEveryAmountToTwoDecimalsHalfUp(String raw, String expected) {
        assertThat(new Money(new BigDecimal(raw)).amount()).isEqualTo(new BigDecimal(expected));
    }

    @Test
    void equalAmountsAreEqualRegardlessOfHowTheyWereWritten() {
        assertThat(Money.of("1.5")).isEqualTo(Money.of("1.50"));
    }

    @Test
    void arithmeticResultsAreRoundedToo() {
        assertThat(Money.of("10.00").times(new BigDecimal("0.155"))).isEqualTo(Money.of("1.55"));
        assertThat(Money.of("852.00").times(new BigDecimal("0.03"))).isEqualTo(Money.of("25.56"));
        assertThat(Money.of("1.10").plus(Money.of("2.20")).minus(Money.of("0.30"))).isEqualTo(Money.of("3.00"));
    }
}
