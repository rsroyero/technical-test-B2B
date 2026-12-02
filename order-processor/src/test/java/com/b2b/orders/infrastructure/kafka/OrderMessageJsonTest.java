package com.b2b.orders.infrastructure.kafka;

import static com.b2b.orders.domain.TestData.blockedClient;
import static com.b2b.orders.domain.TestData.catalog;
import static com.b2b.orders.domain.TestData.discontinuedProduct;
import static com.b2b.orders.domain.TestData.item;
import static com.b2b.orders.domain.TestData.product;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.application.ErrorCategory;
import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.domain.OrderEvaluator;
import com.b2b.orders.domain.TestData.StatementExample;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import com.b2b.orders.domain.validation.InvalidOrderException;
import com.b2b.orders.domain.validation.OrderSubmission;
import com.b2b.orders.domain.validation.OrderValidator;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class OrderMessageJsonTest {

    private static final Path EXAMPLES = Path.of("contracts", "examples");

    private final OrderMessageJson json = new OrderMessageJson();
    private final OrderValidator validator = new OrderValidator();
    private final OrderEvaluator evaluator =
            new OrderEvaluator(new EligibilityPolicy(), new OrderPricer(new TaxPolicy(), new DiscountPolicy()));

    private static byte[] example(String contract, String file) throws IOException {
        return Files.readAllBytes(EXAMPLES.resolve(contract).resolve(file));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static JsonNode tree(byte[] value) throws IOException {
        return OrderMessageJson.MAPPER.readTree(value);
    }

    private static void assertDeadLetter(Runnable read, ErrorCategory category, String cause) {
        assertThatThrownBy(read::run).isInstanceOfSatisfying(DeadLetterException.class, e -> {
            assertThat(e.category()).isEqualTo(category);
            assertThat(e.getMessage()).contains(cause);
        });
    }

    @Nested
    class ReadingOrdersCreated {

        @Test
        void validExampleOfTheContractIsReadWithExactAmounts() throws IOException {
            OrderSubmission submission = json.readOrderCreated(example("orders.created.v1", "valid/order-mx-wholesale.json"));

            Order order = validator.validate(submission);

            assertThat(order.orderId()).isEqualTo("ORD-MX-000147");
            assertThat(order.eventVersion()).isEqualTo(1);
            assertThat(order.items()).extracting(item -> item.unitPrice().toPlainString()).containsExactly("35.5", "82.0");
        }

        static Stream<String> invalidExamples() throws IOException {
            try (Stream<Path> files = Files.list(EXAMPLES.resolve("orders.created.v1").resolve("invalid"))) {
                return files.map(path -> path.getFileName().toString()).sorted().toList().stream();
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("invalidExamples")
        void everyInvalidExampleOfTheContractIsRejected(String file) throws IOException {
            byte[] value = example("orders.created.v1", "invalid/" + file);

            assertThatThrownBy(() -> validator.validate(json.readOrderCreated(value)))
                    .isInstanceOfAny(InvalidOrderException.class, DeadLetterException.class);
        }

        @ParameterizedTest
        @ValueSource(strings = {"{\"orderId\": ", "not json", "", "{} {}"})
        void unreadableMessagesAreDeserializationErrors(String value) {
            assertDeadLetter(() -> json.readOrderCreated(bytes(value)), ErrorCategory.DESERIALIZATION, "not valid JSON");
        }

        @Test
        void emptyRecordIsADeserializationError() {
            assertDeadLetter(() -> json.readOrderCreated(null), ErrorCategory.DESERIALIZATION, "not valid JSON");
        }

        @Test
        void jsonThatIsNotAnObjectIsAValidationError() {
            assertDeadLetter(() -> json.readOrderCreated(bytes("[1, 2]")), ErrorCategory.VALIDATION, "JSON object");
        }

        @Test
        void valuesOfTheWrongTypeAreNotConverted() {
            assertDeadLetter(() -> json.readOrderCreated(bytes("{\"items\": [{\"quantity\": \"24\"}]}")),
                    ErrorCategory.VALIDATION, "items[0].quantity: has the wrong JSON type");
            assertDeadLetter(() -> json.readOrderCreated(bytes("{\"orderId\": 147}")),
                    ErrorCategory.VALIDATION, "orderId: has the wrong JSON type");
            assertDeadLetter(() -> json.readOrderCreated(bytes("{\"eventVersion\": \"1\"}")),
                    ErrorCategory.VALIDATION, "eventVersion: has the wrong JSON type");
        }

        @Test
        void unknownFieldsAreIgnored() {
            OrderSubmission submission = json.readOrderCreated(bytes("{\"orderId\": \"ORD-1\", \"priority\": \"HIGH\"}"));

            assertThat(submission.orderId()).isEqualTo("ORD-1");
        }

        @Test
        void fractionalQuantityReachesTheValidatorInsteadOfBeingTruncated() {
            OrderSubmission submission = json.readOrderCreated(bytes("{\"items\": [{\"quantity\": 1.5}]}"));

            assertThat(submission.items().getFirst().quantity()).isEqualByComparingTo(new BigDecimal("1.5"));
        }

        @Test
        void textFieldsCanBeReadFromAnyJsonForDiagnostics() {
            assertThat(json.textField(bytes("{\"orderId\": \"ORD-1\"}"), "orderId")).contains("ORD-1");
            assertThat(json.textField(bytes("{\"orderId\": 1}"), "orderId")).isEmpty();
            assertThat(json.textField(bytes("oops"), "orderId")).isEmpty();
        }
    }

    @Nested
    class WritingOrdersProcessed {

        @Test
        void approvedOrderOfTheStatementProducesExactlyTheApprovedExample() throws IOException {
            Order order = validator.validate(
                    json.readOrderCreated(example("orders.created.v1", "valid/order-mx-wholesale.json")));
            var event = OrderProcessedEvent.of(order, evaluator.evaluate(order, StatementExample.CATALOG),
                    Instant.parse("2026-09-18T15:42:11Z"));

            assertThat(tree(json.writeOrderProcessed(event)))
                    .isEqualTo(tree(example("orders.processed.v1", "valid/approved.json")));
        }

        @Test
        void rejectedOrderProducesExactlyTheRejectedExample() throws IOException {
            Order order = new Order("01J8ZQ2B7T9V3K5M1N8P4R6S2W", 1, Instant.parse("2026-09-18T16:05:02Z"),
                    "ORD-CO-000032", Market.CO, "CLI-20417", "C1",
                    List.of(item("PRD-101", 30, "12.00"), item("PRD-104", 10, "4.50")));
            var decision = evaluator.evaluate(order, catalog(blockedClient("CLI-20417", Market.CO),
                    product("PRD-101", TaxCategory.REDUCED), discontinuedProduct("PRD-104")));
            var event = OrderProcessedEvent.of(order, decision, Instant.parse("2026-09-18T16:05:03Z"));

            assertThat(tree(json.writeOrderProcessed(event)))
                    .isEqualTo(tree(example("orders.processed.v1", "valid/rejected.json")));
        }
    }
}
