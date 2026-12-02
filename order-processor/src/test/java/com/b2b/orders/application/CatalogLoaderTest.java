package com.b2b.orders.application;

import static com.b2b.orders.domain.TestData.client;
import static com.b2b.orders.domain.TestData.item;
import static com.b2b.orders.domain.TestData.order;
import static com.b2b.orders.domain.TestData.product;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.application.port.CatalogFailure;
import com.b2b.orders.application.port.CatalogUnavailableException;
import com.b2b.orders.application.port.ClientCatalog;
import com.b2b.orders.application.port.ProductCatalog;
import com.b2b.orders.domain.model.CatalogData;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.ClientSnapshot.Segment;
import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class CatalogLoaderTest {

    private static final ClientSnapshot CLIENT = client("CLI-1", Market.MX, Segment.RETAIL, TaxRegime.GENERAL);
    private static final Order ORDER = order(Market.MX, "CLI-1",
            item("PRD-1", 1, "1.00"), item("PRD-2", 1, "1.00"), item("PRD-3", 1, "1.00"), item("PRD-4", 1, "1.00"));

    private static final ClientCatalog CLIENTS = clientId -> Optional.of(CLIENT);
    private static final ProductCatalog PRODUCTS = (productId, market) -> Optional.of(product(productId, TaxCategory.STANDARD));

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CatalogUnavailableException(CatalogFailure.transientFailure("interrupted", 1));
        }
    }

    @Test
    void loadsTheClientAndEveryProduct() {
        CatalogData catalog = new CatalogLoader(CLIENTS, PRODUCTS, Duration.ofSeconds(5), 8).load(ORDER);

        assertThat(catalog.client()).contains(CLIENT);
        assertThat(catalog.products()).containsOnlyKeys("PRD-1", "PRD-2", "PRD-3", "PRD-4");
    }

    @Test
    void lookupsRunInParallelSoTheOrderTakesAsLongAsTheSlowestOne() {
        ProductCatalog slowProducts = (productId, market) -> {
            sleep(Duration.ofMillis(300));
            return PRODUCTS.find(productId, market);
        };

        long start = System.nanoTime();
        new CatalogLoader(CLIENTS, slowProducts, Duration.ofSeconds(5), 8).load(ORDER);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(900));
    }

    @Test
    void neverRunsMoreLookupsAtOnceThanTheLimit() {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        ProductCatalog counting = (productId, market) -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            sleep(Duration.ofMillis(50));
            running.decrementAndGet();
            return PRODUCTS.find(productId, market);
        };

        new CatalogLoader(CLIENTS, counting, Duration.ofSeconds(5), 2).load(ORDER);

        assertThat(maxRunning).hasValueLessThanOrEqualTo(2);
    }

    @Test
    void productsThatWereNotFoundAreLeftOutOfTheCatalog() {
        ProductCatalog partial = (productId, market) -> productId.equals("PRD-2")
                ? Optional.empty()
                : PRODUCTS.find(productId, market);

        CatalogData catalog = new CatalogLoader(CLIENTS, partial, Duration.ofSeconds(5), 8).load(ORDER);

        assertThat(catalog.product("PRD-2")).isEmpty();
        assertThat(catalog.products()).hasSize(3);
    }

    @Test
    void firstFailureEndsTheLoadAndInterruptsTheOtherLookups() throws InterruptedException {
        CountDownLatch slowLookupInterrupted = new CountDownLatch(1);
        ProductCatalog oneFailsOneHangs = (productId, market) -> {
            if (productId.equals("PRD-1")) {
                throw new CatalogUnavailableException(CatalogFailure.permanentFailure("products-api responded 400", 1));
            }
            try {
                Thread.sleep(Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                slowLookupInterrupted.countDown();
            }
            return Optional.empty();
        };

        long start = System.nanoTime();
        assertThatThrownBy(() -> new CatalogLoader(CLIENTS, oneFailsOneHangs, Duration.ofSeconds(5), 8).load(ORDER))
                .isInstanceOfSatisfying(CatalogUnavailableException.class, e ->
                        assertThat(e.failure().kind()).isEqualTo(CatalogFailure.Kind.PERMANENT));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(slowLookupInterrupted.await(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void lookupsThatMissTheDeadlineAreATransientFailure() {
        ProductCatalog hanging = (productId, market) -> {
            sleep(Duration.ofSeconds(5));
            return Optional.empty();
        };

        assertThatThrownBy(() -> new CatalogLoader(CLIENTS, hanging, Duration.ofMillis(200), 8).load(ORDER))
                .isInstanceOfSatisfying(CatalogUnavailableException.class, e -> {
                    assertThat(e.failure().kind()).isEqualTo(CatalogFailure.Kind.TRANSIENT);
                    assertThat(e.failure().cause()).contains("did not finish within 200 ms");
                });
    }

    @Test
    void lookupsLogWithTheContextOfTheOrder() {
        AtomicReference<String> seenOrderId = new AtomicReference<>();
        ClientCatalog recording = clientId -> {
            seenOrderId.set(MDC.get("orderId"));
            return Optional.of(CLIENT);
        };
        MDC.put("orderId", "ORD-1");
        try {
            new CatalogLoader(recording, PRODUCTS, Duration.ofSeconds(5), 8).load(ORDER);
        } finally {
            MDC.clear();
        }

        assertThat(seenOrderId).hasValue("ORD-1");
    }
}
