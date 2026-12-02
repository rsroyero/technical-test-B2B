package com.b2b.orders.domain.eligibility;

import static com.b2b.orders.domain.TestData.blockedClient;
import static com.b2b.orders.domain.TestData.catalog;
import static com.b2b.orders.domain.TestData.catalogWithoutClient;
import static com.b2b.orders.domain.TestData.client;
import static com.b2b.orders.domain.TestData.discontinuedProduct;
import static com.b2b.orders.domain.TestData.item;
import static com.b2b.orders.domain.TestData.order;
import static com.b2b.orders.domain.TestData.product;
import static com.b2b.orders.domain.model.RejectionCode.CLIENT_BLOCKED;
import static com.b2b.orders.domain.model.RejectionCode.CLIENT_MARKET_MISMATCH;
import static com.b2b.orders.domain.model.RejectionCode.CLIENT_NOT_FOUND;
import static com.b2b.orders.domain.model.RejectionCode.PRODUCT_DISCONTINUED;
import static com.b2b.orders.domain.model.RejectionCode.PRODUCT_NOT_FOUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.ClientSnapshot.Segment;
import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import com.b2b.orders.domain.model.Violation;
import java.util.List;
import org.junit.jupiter.api.Test;

class EligibilityPolicyTest {

    private final EligibilityPolicy policy = new EligibilityPolicy();

    private static final ClientSnapshot ACTIVE_MX = client("CLI-1", Market.MX, Segment.RETAIL, TaxRegime.GENERAL);
    private static final Order ORDER_MX = order(Market.MX, "CLI-1", item("PRD-1", 1, "1.00"), item("PRD-2", 1, "1.00"));

    @Test
    void activeClientOfTheMarketWithActiveProductsIsEligible() {
        List<Violation> violations = policy.check(ORDER_MX,
                catalog(ACTIVE_MX, product("PRD-1", TaxCategory.STANDARD), product("PRD-2", TaxCategory.REDUCED)));

        assertThat(violations).isEmpty();
    }

    @Test
    void unknownClientIsRejected() {
        List<Violation> violations = policy.check(ORDER_MX,
                catalogWithoutClient(product("PRD-1", TaxCategory.STANDARD), product("PRD-2", TaxCategory.STANDARD)));

        assertThat(violations).extracting(Violation::code, Violation::productId, Violation::message)
                .containsExactly(tuple(CLIENT_NOT_FOUND, null, "Client CLI-1 does not exist"));
    }

    @Test
    void blockedClientIsRejected() {
        List<Violation> violations = policy.check(ORDER_MX,
                catalog(blockedClient("CLI-1", Market.MX),
                        product("PRD-1", TaxCategory.STANDARD), product("PRD-2", TaxCategory.STANDARD)));

        assertThat(violations).extracting(Violation::code, Violation::message)
                .containsExactly(tuple(CLIENT_BLOCKED, "Client CLI-1 is BLOCKED"));
    }

    @Test
    void clientOfAnotherMarketIsRejected() {
        ClientSnapshot colombian = client("CLI-1", Market.CO, Segment.RETAIL, TaxRegime.GENERAL);

        List<Violation> violations = policy.check(ORDER_MX,
                catalog(colombian, product("PRD-1", TaxCategory.STANDARD), product("PRD-2", TaxCategory.STANDARD)));

        assertThat(violations).extracting(Violation::code, Violation::message)
                .containsExactly(tuple(CLIENT_MARKET_MISMATCH, "Client CLI-1 belongs to market CO, not to market MX"));
    }

    @Test
    void productNotOfferedInTheMarketIsRejected() {
        List<Violation> violations = policy.check(ORDER_MX, catalog(ACTIVE_MX, product("PRD-1", TaxCategory.STANDARD)));

        assertThat(violations).extracting(Violation::code, Violation::productId, Violation::message)
                .containsExactly(tuple(PRODUCT_NOT_FOUND, "PRD-2", "Product PRD-2 is not available in market MX"));
    }

    @Test
    void discontinuedProductIsRejected() {
        List<Violation> violations = policy.check(ORDER_MX,
                catalog(ACTIVE_MX, product("PRD-1", TaxCategory.STANDARD), discontinuedProduct("PRD-2")));

        assertThat(violations).extracting(Violation::code, Violation::productId, Violation::message)
                .containsExactly(tuple(PRODUCT_DISCONTINUED, "PRD-2", "Product PRD-2 is DISCONTINUED"));
    }

    @Test
    void reportsEveryBrokenRuleClientFirstThenProductsInLineOrder() {
        Order order = order(Market.MX, "CLI-1",
                item("PRD-3", 1, "1.00"), item("PRD-1", 1, "1.00"), item("PRD-2", 1, "1.00"));
        ClientSnapshot blockedInColombia = blockedClient("CLI-1", Market.CO);

        List<Violation> violations = policy.check(order,
                catalog(blockedInColombia, discontinuedProduct("PRD-3"), product("PRD-1", TaxCategory.STANDARD)));

        assertThat(violations).extracting(Violation::code, Violation::productId).containsExactly(
                tuple(CLIENT_BLOCKED, null),
                tuple(CLIENT_MARKET_MISMATCH, null),
                tuple(PRODUCT_DISCONTINUED, "PRD-3"),
                tuple(PRODUCT_NOT_FOUND, "PRD-2"));
    }

    @Test
    void productsAreStillCheckedWhenTheClientDoesNotExist() {
        List<Violation> violations = policy.check(ORDER_MX, catalogWithoutClient(discontinuedProduct("PRD-1")));

        assertThat(violations).extracting(Violation::code)
                .containsExactly(CLIENT_NOT_FOUND, PRODUCT_DISCONTINUED, PRODUCT_NOT_FOUND);
    }
}
