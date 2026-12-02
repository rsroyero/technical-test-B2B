package com.b2b.orders.domain.validation;

import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public final class OrderValidator {

    static final Pattern BUSINESS_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$");
    static final int MAX_EVENT_ID_LENGTH = 128;
    static final int MAX_CHANNEL_LENGTH = 32;

    private static final String REQUIRED = "is required";
    private static final String NOT_A_POSITIVE_INTEGER = "must be an integer greater than 0";
    private static final String BUSINESS_ID_FORMAT =
            "must be 1-64 characters: letters, digits, '-' or '_', starting with a letter or digit";

    public Order validate(OrderSubmission submission) {
        return new Validation().run(submission);
    }

    private static final class Validation {

        private final List<ValidationError> errors = new ArrayList<>();

        Order run(OrderSubmission submission) {
            String eventId = eventId(submission.eventId());
            long eventVersion = positiveInteger("eventVersion", submission.eventVersion(), Long.MAX_VALUE);
            Instant occurredAt = occurredAt(submission.occurredAt());
            String orderId = businessId("orderId", submission.orderId());
            Market market = market(submission.market());
            checkCurrency(submission.currency(), market);
            String clientId = businessId("clientId", submission.clientId());
            String channel = channel(submission.channel());
            List<OrderItem> items = items(submission.items());

            if (!errors.isEmpty()) {
                throw new InvalidOrderException(errors);
            }
            return new Order(eventId, eventVersion, occurredAt, orderId, market, clientId, channel, items);
        }

        private String eventId(String value) {
            if (value == null || value.isBlank()) {
                reject("eventId", REQUIRED);
            } else if (value.length() > MAX_EVENT_ID_LENGTH) {
                reject("eventId", "must be at most " + MAX_EVENT_ID_LENGTH + " characters");
            }
            return value;
        }

        private Instant occurredAt(String value) {
            if (value == null) {
                return null;
            }
            try {
                return Instant.parse(value);
            } catch (DateTimeParseException e) {
                reject("occurredAt", "must be an ISO-8601 date-time, e.g. 2026-09-18T15:42:10Z");
                return null;
            }
        }

        private String businessId(String field, String value) {
            if (value == null) {
                reject(field, REQUIRED);
            } else if (!BUSINESS_ID.matcher(value).matches()) {
                reject(field, BUSINESS_ID_FORMAT);
            }
            return value;
        }

        private Market market(String value) {
            if (value == null) {
                reject("market", REQUIRED);
                return null;
            }
            Optional<Market> market = parseEnum(Market.class, value);
            if (market.isEmpty()) {
                reject("market", "must be one of " + Arrays.toString(Market.values()));
            }
            return market.orElse(null);
        }

        private void checkCurrency(String value, Market market) {
            if (value == null) {
                reject("currency", REQUIRED);
                return;
            }
            Optional<Currency> currency = parseEnum(Currency.class, value);
            if (currency.isEmpty()) {
                reject("currency", "must be one of " + Arrays.toString(Currency.values()));
            } else if (market != null && currency.get() != market.currency()) {
                reject("currency", "must be " + market.currency() + " for market " + market);
            }
        }

        private String channel(String value) {
            if (value != null && value.length() > MAX_CHANNEL_LENGTH) {
                reject("channel", "must be at most " + MAX_CHANNEL_LENGTH + " characters");
            }
            return value;
        }

        private List<OrderItem> items(List<OrderSubmission.Item> values) {
            if (values == null) {
                reject("items", REQUIRED);
                return List.of();
            }
            if (values.isEmpty()) {
                reject("items", "must contain at least one item");
                return List.of();
            }
            var items = new ArrayList<OrderItem>();
            for (int index = 0; index < values.size(); index++) {
                items.add(item("items[" + index + "]", values.get(index)));
            }
            checkNoProductIsRepeated(values);
            return items;
        }

        private OrderItem item(String path, OrderSubmission.Item value) {
            if (value == null) {
                reject(path, REQUIRED);
                return null;
            }
            String productId = businessId(path + ".productId", value.productId());
            int quantity = (int) positiveInteger(path + ".quantity", value.quantity(), Integer.MAX_VALUE);
            BigDecimal unitPrice = unitPrice(path + ".unitPrice", value.unitPrice());

            return errors.isEmpty() ? new OrderItem(productId, quantity, unitPrice) : null;
        }

        private BigDecimal unitPrice(String field, BigDecimal value) {
            if (value == null) {
                reject(field, REQUIRED);
            } else if (value.signum() < 0) {
                reject(field, "must be greater than or equal to 0");
            }
            return value;
        }

        private void checkNoProductIsRepeated(List<OrderSubmission.Item> values) {
            Map<String, Integer> firstLineOfProduct = new HashMap<>();
            for (int index = 0; index < values.size(); index++) {
                OrderSubmission.Item value = values.get(index);
                if (value == null || value.productId() == null) {
                    continue;
                }
                Integer firstLine = firstLineOfProduct.putIfAbsent(value.productId(), index);
                if (firstLine != null) {
                    reject("items[" + index + "].productId",
                            "repeats the product of items[" + firstLine + "]; each product must appear once");
                }
            }
        }

        private long positiveInteger(String field, BigDecimal value, long max) {
            if (value == null) {
                reject(field, REQUIRED);
                return 0;
            }
            if (!isWholeNumberBetween(value, 1, max)) {
                reject(field, NOT_A_POSITIVE_INTEGER);
                return 0;
            }
            return value.longValueExact();
        }

        private static boolean isWholeNumberBetween(BigDecimal value, long min, long max) {
            return value.stripTrailingZeros().scale() <= 0
                    && value.compareTo(BigDecimal.valueOf(min)) >= 0
                    && value.compareTo(BigDecimal.valueOf(max)) <= 0;
        }

        private void reject(String field, String message) {
            errors.add(new ValidationError(field, message));
        }
    }

    private static <E extends Enum<E>> Optional<E> parseEnum(Class<E> type, String value) {
        return Arrays.stream(type.getEnumConstants()).filter(constant -> constant.name().equals(value)).findFirst();
    }
}
