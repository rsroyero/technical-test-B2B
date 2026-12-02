package com.b2b.orders.domain.model;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModelInvariantsTest {

    private static final OrderItem ITEM = new OrderItem("PRD-1", 1, BigDecimal.ONE);

    @Test
    void anOrderNeedsItemsAndAPositiveRevision() {
        assertThatThrownBy(() -> new Order("E", 1, null, "O", Market.MX, "C", null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Order("E", 0, null, "O", Market.MX, "C", null, List.of(ITEM)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anItemNeedsAPositiveQuantityAndANonNegativePrice() {
        assertThatThrownBy(() -> new OrderItem("PRD-1", 0, BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderItem("PRD-1", 1, new BigDecimal("-0.01")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRejectionNeedsAtLeastOneViolation() {
        assertThatThrownBy(() -> RejectionReason.of(List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
