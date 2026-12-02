package com.b2b.orders.domain;

import com.b2b.orders.domain.model.CatalogData;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.ClientSnapshot.Segment;
import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderItem;
import com.b2b.orders.domain.model.ProductSnapshot;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class TestData {

    private TestData() {
    }

    public static OrderItem item(String productId, int quantity, String unitPrice) {
        return new OrderItem(productId, quantity, new BigDecimal(unitPrice));
    }

    public static Order order(Market market, String clientId, OrderItem... items) {
        return new Order("EVT-1", 1, Instant.parse("2026-09-18T15:42:10Z"), "ORD-1", market, clientId, "C1",
                List.of(items));
    }

    public static ClientSnapshot client(String clientId, Market market, Segment segment, TaxRegime regime) {
        return new ClientSnapshot(clientId, "Client " + clientId, ClientSnapshot.Status.ACTIVE, segment, regime,
                market);
    }

    public static ClientSnapshot blockedClient(String clientId, Market market) {
        return new ClientSnapshot(clientId, "Client " + clientId, ClientSnapshot.Status.BLOCKED, Segment.RETAIL,
                TaxRegime.GENERAL, market);
    }

    public static ProductSnapshot product(String productId, TaxCategory category) {
        return new ProductSnapshot(productId, "Product " + productId, "SKU-" + productId,
                ProductSnapshot.Status.ACTIVE, category);
    }

    public static ProductSnapshot discontinuedProduct(String productId) {
        return new ProductSnapshot(productId, "Product " + productId, "SKU-" + productId,
                ProductSnapshot.Status.DISCONTINUED, TaxCategory.STANDARD);
    }

    public static CatalogData catalog(ClientSnapshot client, ProductSnapshot... products) {
        return new CatalogData(Optional.ofNullable(client), byId(products));
    }

    public static CatalogData catalogWithoutClient(ProductSnapshot... products) {
        return new CatalogData(Optional.empty(), byId(products));
    }

    private static Map<String, ProductSnapshot> byId(ProductSnapshot... products) {
        return Arrays.stream(products).collect(Collectors.toMap(ProductSnapshot::productId, Function.identity()));
    }

    public static final class StatementExample {

        public static final ClientSnapshot CLIENT =
                client("CLI-99821", Market.MX, Segment.WHOLESALE, TaxRegime.GENERAL);

        public static final Order ORDER = order(Market.MX, "CLI-99821",
                item("PRD-001", 24, "35.5"),
                item("PRD-008", 12, "82.0"));

        public static final CatalogData CATALOG = catalog(CLIENT,
                product("PRD-001", TaxCategory.STANDARD),
                product("PRD-008", TaxCategory.STANDARD));

        private StatementExample() {
        }
    }
}
