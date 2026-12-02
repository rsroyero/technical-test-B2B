package com.b2b.orders.domain.pricing;

import static com.b2b.orders.domain.TestData.catalog;
import static com.b2b.orders.domain.TestData.client;
import static com.b2b.orders.domain.TestData.item;
import static com.b2b.orders.domain.TestData.order;
import static com.b2b.orders.domain.TestData.product;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.domain.TestData.StatementExample;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.ClientSnapshot.Segment;
import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Money;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OrderPricerTest {

    private final OrderPricer pricer = new OrderPricer(new TaxPolicy(), new DiscountPolicy());

    private static final ClientSnapshot RETAIL_MX = client("CLI-1", Market.MX, Segment.RETAIL, TaxRegime.GENERAL);

    private PricedLine priceSingleLine(ClientSnapshot client, TaxCategory category, int quantity, String unitPrice) {
        Order order = order(client.market(), client.clientId(), item("PRD-1", quantity, unitPrice));
        return pricer.price(order, client, catalog(client, product("PRD-1", category))).lines().getFirst();
    }

    private static void assertLine(PricedLine line, String gross, String discount, String net, String tax,
            String total) {
        assertThat(line.grossSubtotal()).as("grossSubtotal").isEqualTo(Money.of(gross));
        assertThat(line.discount()).as("discount").isEqualTo(Money.of(discount));
        assertThat(line.netSubtotal()).as("netSubtotal").isEqualTo(Money.of(net));
        assertThat(line.tax()).as("tax").isEqualTo(Money.of(tax));
        assertThat(line.lineTotal()).as("lineTotal").isEqualTo(Money.of(total));
    }

    @Nested
    class StatementExampleAcceptance {

        @Test
        void producesExactlyTheOutputExampleOfTheStatement() {
            PricedOrder priced = pricer.price(StatementExample.ORDER, StatementExample.CLIENT, StatementExample.CATALOG);

            assertLine(priced.lines().get(0), "852.00", "25.56", "826.44", "132.23", "958.67");
            assertLine(priced.lines().get(1), "984.00", "0.00", "984.00", "157.44", "1141.44");
            assertThat(priced.totals()).isEqualTo(new Totals(
                    Money.of("1836.00"), Money.of("25.56"), Money.of("1810.44"), Money.of("289.67"),
                    Money.of("2100.11")));
        }
    }

    @Nested
    class TaxByMarketAndCategory {

        @ParameterizedTest(name = "{0} {1}: 10 x 100.00 -> tax {2}")
        @CsvSource({
            "MX, STANDARD, 160.00", "MX, REDUCED, 80.00",  "MX, EXEMPT, 0.00",
            "CO, STANDARD, 190.00", "CO, REDUCED, 50.00",  "CO, EXEMPT, 0.00",
            "PE, STANDARD, 180.00", "PE, REDUCED, 100.00", "PE, EXEMPT, 0.00",
        })
        void appliesTheRateOfTheMarketAndCategory(Market market, TaxCategory category, String tax) {
            ClientSnapshot client = client("CLI-1", market, Segment.RETAIL, TaxRegime.GENERAL);

            PricedLine line = priceSingleLine(client, category, 10, "100.00");

            assertThat(line.tax()).isEqualTo(Money.of(tax));
            assertThat(line.lineTotal()).isEqualTo(Money.of("1000.00").plus(Money.of(tax)));
        }

        @Test
        void exemptClientPaysNoTaxEvenOnStandardProducts() {
            ClientSnapshot exempt = client("CLI-1", Market.CO, Segment.RETAIL, TaxRegime.EXEMPT);

            PricedLine line = priceSingleLine(exempt, TaxCategory.STANDARD, 10, "100.00");

            assertLine(line, "1000.00", "0.00", "1000.00", "0.00", "1000.00");
            assertThat(line.taxRate()).isEqualByComparingTo("0");
        }
    }

    @Nested
    class WholesaleDiscount {

        private static final ClientSnapshot WHOLESALE =
                client("CLI-1", Market.MX, Segment.WHOLESALE, TaxRegime.GENERAL);

        @ParameterizedTest(name = "{0} units x 10.00 -> discount {1}")
        @CsvSource({
            "19, 0.00",
            "20, 6.00",
            "21, 6.30",
        })
        void appliesFromTwentyUnitsOfTheSameProduct(int quantity, String discount) {
            PricedLine line = priceSingleLine(WHOLESALE, TaxCategory.EXEMPT, quantity, "10.00");

            assertThat(line.discount()).isEqualTo(Money.of(discount));
            assertThat(line.netSubtotal()).isEqualTo(line.grossSubtotal().minus(line.discount()));
        }

        @Test
        void isEvaluatedPerLineNotOnTheOrderTotal() {
            Order order = order(Market.MX, "CLI-1", item("PRD-1", 15, "10.00"), item("PRD-2", 15, "10.00"));

            PricedOrder priced = pricer.price(order, WHOLESALE,
                    catalog(WHOLESALE, product("PRD-1", TaxCategory.EXEMPT), product("PRD-2", TaxCategory.EXEMPT)));

            assertThat(priced.totals().discount()).isEqualTo(Money.ZERO);
        }

        @Test
        void retailClientsNeverGetIt() {
            assertThat(priceSingleLine(RETAIL_MX, TaxCategory.EXEMPT, 500, "10.00").discount()).isEqualTo(Money.ZERO);
        }

        @Test
        void taxIsComputedOnTheDiscountedSubtotal() {
            PricedLine line = priceSingleLine(WHOLESALE, TaxCategory.STANDARD, 20, "10.00");

            assertLine(line, "200.00", "6.00", "194.00", "31.04", "225.04");
        }
    }

    @Nested
    class Rounding {

        @Test
        void roundsHalfUpAtEachStep() {
            ClientSnapshot client = client("CLI-1", Market.CO, Segment.RETAIL, TaxRegime.GENERAL);

            assertLine(priceSingleLine(client, TaxCategory.REDUCED, 1, "0.10"), "0.10", "0.00", "0.10", "0.01", "0.11");
        }

        @Test
        void discountIsRoundedBeforeComputingTheNetSubtotal() {
            ClientSnapshot wholesale = client("CLI-1", Market.MX, Segment.WHOLESALE, TaxRegime.GENERAL);

            assertLine(priceSingleLine(wholesale, TaxCategory.STANDARD, 20, "0.025"),
                    "0.50", "0.02", "0.48", "0.08", "0.56");
        }

        @Test
        void unitPricesWithMoreThanTwoDecimalsAreRoundedOnTheSubtotal() {
            assertThat(priceSingleLine(RETAIL_MX, TaxCategory.EXEMPT, 3, "0.335").grossSubtotal())
                    .isEqualTo(Money.of("1.01"));
        }

        @Test
        void orderTotalsAddUpTheRoundedLineAmounts() {
            Order order = order(Market.MX, "CLI-1",
                    item("PRD-1", 1, "1.03"), item("PRD-2", 1, "1.03"), item("PRD-3", 1, "1.03"));

            PricedOrder priced = pricer.price(order, RETAIL_MX, catalog(RETAIL_MX,
                    product("PRD-1", TaxCategory.STANDARD),
                    product("PRD-2", TaxCategory.STANDARD),
                    product("PRD-3", TaxCategory.STANDARD)));

            assertThat(priced.totals()).isEqualTo(new Totals(
                    Money.of("3.09"), Money.ZERO, Money.of("3.09"), Money.of("0.48"), Money.of("3.57")));
        }

        @Test
        void freeItemsProduceZeroAmounts() {
            assertLine(priceSingleLine(RETAIL_MX, TaxCategory.STANDARD, 5, "0"), "0", "0", "0", "0", "0");
        }
    }

    @Nested
    class Traceability {

        @Test
        void keepsLineOrderProductDataAndAppliedRates() {
            PricedOrder priced = pricer.price(StatementExample.ORDER, StatementExample.CLIENT, StatementExample.CATALOG);

            PricedLine first = priced.lines().getFirst();
            assertThat(priced.lines()).extracting(line -> line.item().productId()).containsExactly("PRD-001", "PRD-008");
            assertThat(first.product().sku()).isEqualTo("SKU-PRD-001");
            assertThat(first.discountRate()).isEqualByComparingTo("0.03");
            assertThat(first.taxRate()).isEqualByComparingTo("0.16");
        }
    }

    @Test
    void refusesToPriceAnOrderWithAMissingProduct() {
        Order order = order(Market.MX, "CLI-1", item("PRD-404", 1, "1.00"));

        assertThatThrownBy(() -> pricer.price(order, RETAIL_MX, catalog(RETAIL_MX)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PRD-404");
    }
}
