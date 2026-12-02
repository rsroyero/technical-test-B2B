package com.b2b.orders.domain;

import static com.b2b.orders.domain.TestData.blockedClient;
import static com.b2b.orders.domain.TestData.catalog;
import static com.b2b.orders.domain.TestData.discontinuedProduct;
import static com.b2b.orders.domain.TestData.item;
import static com.b2b.orders.domain.TestData.order;
import static com.b2b.orders.domain.TestData.product;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.b2b.orders.domain.TestData.StatementExample;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Money;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import com.b2b.orders.domain.model.RejectionCode;
import com.b2b.orders.domain.model.Violation;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import org.junit.jupiter.api.Test;

class OrderEvaluatorTest {

    private final OrderEvaluator evaluator = new OrderEvaluator(
            new EligibilityPolicy(), new OrderPricer(new TaxPolicy(), new DiscountPolicy()));

    @Test
    void eligibleOrderIsApprovedWithItsAmounts() {
        OrderDecision decision = evaluator.evaluate(StatementExample.ORDER, StatementExample.CATALOG);

        assertThat(decision).isInstanceOfSatisfying(OrderDecision.Approved.class, approved -> {
            assertThat(approved.client()).isEqualTo(StatementExample.CLIENT);
            assertThat(approved.pricing().totals().grandTotal()).isEqualTo(Money.of("2100.11"));
        });
    }

    @Test
    void ineligibleOrderIsRejectedWithEveryReasonAndNoAmounts() {
        Order order = order(Market.CO, "CLI-20417", item("PRD-101", 30, "12.00"), item("PRD-104", 10, "4.50"));

        OrderDecision decision = evaluator.evaluate(order, catalog(blockedClient("CLI-20417", Market.CO),
                product("PRD-101", TaxCategory.REDUCED), discontinuedProduct("PRD-104")));

        assertThat(decision).isInstanceOfSatisfying(OrderDecision.Rejected.class, rejected -> {
            assertThat(rejected.reason().message()).isEqualTo("Order rejected: 2 rule violation(s)");
            assertThat(rejected.reason().violations())
                    .extracting(Violation::code, Violation::productId, Violation::message)
                    .containsExactly(
                            tuple(RejectionCode.CLIENT_BLOCKED, null, "Client CLI-20417 is BLOCKED"),
                            tuple(RejectionCode.PRODUCT_DISCONTINUED, "PRD-104", "Product PRD-104 is DISCONTINUED"));
        });
    }
}
