package com.b2b.orders.domain.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class OrderValidatorTest {

    private static final String BUSINESS_ID_FORMAT =
            "must be 1-64 characters: letters, digits, '-' or '_', starting with a letter or digit";

    private final OrderValidator validator = new OrderValidator();

    @Test
    void acceptsTheStatementExample() {
        Order order = validator.validate(valid().build());

        assertThat(order.eventId()).isEqualTo("01J8ZP6M5E4RH0K7Y2N9A3TQWX");
        assertThat(order.eventVersion()).isEqualTo(1);
        assertThat(order.occurredAt()).isEqualTo(Instant.parse("2026-09-18T15:42:10Z"));
        assertThat(order.orderId()).isEqualTo("ORD-MX-000147");
        assertThat(order.market()).isEqualTo(Market.MX);
        assertThat(order.clientId()).isEqualTo("CLI-99821");
        assertThat(order.channel()).isEqualTo("C1");
        assertThat(order.items()).containsExactly(
                new OrderItem("PRD-001", 24, new BigDecimal("35.5")),
                new OrderItem("PRD-008", 12, new BigDecimal("82.0")));
    }

    @Test
    void occurredAtAndChannelAreOptional() {
        Order order = validator.validate(valid().occurredAt(null).channel(null).build());

        assertThat(order.occurredAt()).isNull();
        assertThat(order.channel()).isNull();
    }

    @Test
    void reportsEveryMissingRequiredFieldAtOnce() {
        OrderSubmission empty = new OrderSubmission(null, null, null, null, null, null, null, null, null);

        List<ValidationError> errors = errorsOf(empty);

        assertThat(errors).extracting(ValidationError::field).containsExactly(
                "eventId", "eventVersion", "orderId", "market", "currency", "clientId", "items");
        assertThat(errors).extracting(ValidationError::message).containsOnly("is required");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidOrders")
    void rejectsAnOrderThatBreaksTheContract(String rule, Submission submission, String field, String message) {
        assertThat(errorsOf(submission.build())).containsExactly(new ValidationError(field, message));
    }

    static Stream<Arguments> invalidOrders() {
        return Stream.of(
                invalid("currency must match the market", valid().currency("COP"),
                        "currency", "must be MXN for market MX"),
                invalid("only MX, CO and PE are supported", valid().market("AR"),
                        "market", "must be one of [MX, CO, PE]"),
                invalid("market is case sensitive", valid().market("mx"),
                        "market", "must be one of [MX, CO, PE]"),
                invalid("unknown currency", valid().currency("USD"),
                        "currency", "must be one of [MXN, COP, PEN]"),
                invalid("at least one item", valid().items(),
                        "items", "must contain at least one item"),
                invalid("quantity zero", valid().items(item("PRD-001", "0", "1")),
                        "items[0].quantity", "must be an integer greater than 0"),
                invalid("negative quantity", valid().items(item("PRD-001", "-1", "1")),
                        "items[0].quantity", "must be an integer greater than 0"),
                invalid("fractional quantity", valid().items(item("PRD-001", "1.5", "1")),
                        "items[0].quantity", "must be an integer greater than 0"),
                invalid("quantity larger than an int", valid().items(item("PRD-001", "3000000000", "1")),
                        "items[0].quantity", "must be an integer greater than 0"),
                invalid("negative unit price", valid().items(item("PRD-001", "1", "-0.01")),
                        "items[0].unitPrice", "must be greater than or equal to 0"),
                invalid("product repeated in the same order",
                        valid().items(item("PRD-001", "1", "1"), item("PRD-008", "1", "1"), item("PRD-001", "2", "1")),
                        "items[2].productId", "repeats the product of items[0]; each product must appear once"),
                invalid("item missing", valid().items((OrderSubmission.Item) null),
                        "items[0]", "is required"),
                invalid("item without unit price", valid().items(item("PRD-001", "1", null)),
                        "items[0].unitPrice", "is required"),
                invalid("eventVersion zero", valid().eventVersion("0"),
                        "eventVersion", "must be an integer greater than 0"),
                invalid("fractional eventVersion", valid().eventVersion("1.5"),
                        "eventVersion", "must be an integer greater than 0"),
                invalid("orderId with spaces", valid().orderId("ORD 1"),
                        "orderId", BUSINESS_ID_FORMAT),
                invalid("clientId longer than 64 characters", valid().clientId("C".repeat(65)),
                        "clientId", BUSINESS_ID_FORMAT),
                invalid("productId with path characters", valid().items(item("../PRD", "1", "1")),
                        "items[0].productId", BUSINESS_ID_FORMAT),
                invalid("blank eventId", valid().eventId("  "),
                        "eventId", "is required"),
                invalid("eventId longer than 128 characters", valid().eventId("E".repeat(129)),
                        "eventId", "must be at most 128 characters"),
                invalid("occurredAt that is not a date", valid().occurredAt("yesterday"),
                        "occurredAt", "must be an ISO-8601 date-time, e.g. 2026-09-18T15:42:10Z"),
                invalid("channel longer than 32 characters", valid().channel("C".repeat(33)),
                        "channel", "must be at most 32 characters"));
    }

    @Test
    void acceptsWholeNumbersWrittenWithDecimals() {
        Order order = validator.validate(valid().items(item("PRD-001", "3.00", "1")).build());

        assertThat(order.items().getFirst().quantity()).isEqualTo(3);
    }

    @Test
    void acceptsFreeItemsAndTheLongestIdentifiers() {
        String longest = "P".repeat(64);

        Order order = validator.validate(valid().items(item(longest, "1", "0")).build());

        assertThat(order.items().getFirst().productId()).isEqualTo(longest);
    }

    @Test
    void reportsProblemsInDifferentLinesTogether() {
        OrderSubmission submission = valid().items(item("PRD-001", "0", "1"), item("PRD-008", "1", "-5")).build();

        assertThat(errorsOf(submission)).extracting(ValidationError::field)
                .containsExactly("items[0].quantity", "items[1].unitPrice");
    }

    @Test
    void theErrorMessageListsEveryProblemForDiagnosis() {
        assertThatThrownBy(() -> validator.validate(valid().market("AR").currency("USD").build()))
                .isInstanceOf(InvalidOrderException.class)
                .hasMessageContaining("market: must be one of")
                .hasMessageContaining("currency: must be one of");
    }

    private List<ValidationError> errorsOf(OrderSubmission submission) {
        return catchThrowableOfType(InvalidOrderException.class, () -> validator.validate(submission)).errors();
    }

    private static Arguments invalid(String rule, Submission submission, String field, String message) {
        return Arguments.of(rule, submission, field, message);
    }

    private static OrderSubmission.Item item(String productId, String quantity, String unitPrice) {
        return new OrderSubmission.Item(productId, decimal(quantity), decimal(unitPrice));
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private static Submission valid() {
        return new Submission();
    }

    static final class Submission {
        private String eventId = "01J8ZP6M5E4RH0K7Y2N9A3TQWX";
        private BigDecimal eventVersion = BigDecimal.ONE;
        private String occurredAt = "2026-09-18T15:42:10Z";
        private String orderId = "ORD-MX-000147";
        private String market = "MX";
        private String currency = "MXN";
        private String clientId = "CLI-99821";
        private String channel = "C1";
        private List<OrderSubmission.Item> items =
                List.of(item("PRD-001", "24", "35.5"), item("PRD-008", "12", "82.0"));

        Submission eventId(String value) {
            eventId = value;
            return this;
        }

        Submission eventVersion(String value) {
            eventVersion = decimal(value);
            return this;
        }

        Submission occurredAt(String value) {
            occurredAt = value;
            return this;
        }

        Submission orderId(String value) {
            orderId = value;
            return this;
        }

        Submission market(String value) {
            market = value;
            return this;
        }

        Submission currency(String value) {
            currency = value;
            return this;
        }

        Submission clientId(String value) {
            clientId = value;
            return this;
        }

        Submission channel(String value) {
            channel = value;
            return this;
        }

        Submission items(OrderSubmission.Item... values) {
            items = Arrays.asList(values); // unlike List.of, keeps null entries
            return this;
        }

        OrderSubmission build() {
            return new OrderSubmission(eventId, eventVersion, occurredAt, orderId, market, currency, clientId,
                    channel, items);
        }

        @Override
        public String toString() {
            return "submission";
        }
    }
}
