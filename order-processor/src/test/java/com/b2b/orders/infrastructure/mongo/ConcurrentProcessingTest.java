package com.b2b.orders.infrastructure.mongo;

import static com.b2b.orders.domain.TestData.client;
import static com.b2b.orders.domain.TestData.product;
import static com.mongodb.client.model.Filters.eq;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.CatalogLoader;
import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.application.OutboxDelivery;
import com.b2b.orders.application.ProcessOrderUseCase;
import com.b2b.orders.application.ProcessingOutcome;
import com.b2b.orders.domain.OrderEvaluator;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.model.ClientSnapshot.Segment;
import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import com.b2b.orders.domain.validation.OrderSubmission;
import com.b2b.orders.domain.validation.OrderValidator;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Several instances processing the same order at the same time, against a real MongoDB: the in-memory
 * repository cannot show that the conditional upsert and its duplicate key behave as the design assumes.
 */
@Testcontainers(disabledWithoutDocker = true)
class ConcurrentProcessingTest {

    @Container
    static final MongoDBContainer mongo = new MongoDBContainer("mongo:6");

    private static final String ORDER_ID = "ORD-MX-000147";
    private static final int INSTANCES = 8;

    private static MongoClient client;
    private MongoCollection<Document> orders;
    private final Queue<OrderProcessedEvent> published = new ConcurrentLinkedQueue<>();
    private ProcessOrderUseCase useCase;

    @BeforeAll
    static void connect() {
        client = MongoClients.create(mongo.getConnectionString());
    }

    @AfterAll
    static void disconnect() {
        client.close();
    }

    @BeforeEach
    void startFromAnEmptyCollection() {
        orders = client.getDatabase("orders").getCollection(MongoOrderRepository.COLLECTION);
        orders.drop();
        var repository = new MongoOrderRepository(orders, Clock.systemUTC());
        repository.createIndexes();

        var wholesale = client("CLI-99821", Market.MX, Segment.WHOLESALE, TaxRegime.GENERAL);
        var catalog = new CatalogLoader(
                clientId -> Optional.of(wholesale),
                (productId, market) -> Optional.of(product(productId, TaxCategory.STANDARD)),
                Duration.ofSeconds(5), 8);
        useCase = new ProcessOrderUseCase(new OrderValidator(),
                catalog,
                new OrderEvaluator(new EligibilityPolicy(), new OrderPricer(new TaxPolicy(), new DiscountPolicy())),
                repository,
                new OutboxDelivery(published::add, repository),
                Clock.systemUTC());
    }

    @RepeatedTest(5)
    void sameEventProcessedByManyInstancesHasExactlyOneEffect() throws Exception {
        List<ProcessingOutcome> outcomes = inParallel(IntStream.range(0, INSTANCES)
                .mapToObj(i -> (Callable<ProcessingOutcome>) () -> useCase.process(submission("EVT-1", 1)))
                .toList());

        assertThat(outcomes).filteredOn(ProcessingOutcome.Processed.class::isInstance).hasSize(1);
        assertThat(outcomes).filteredOn(ProcessingOutcome.Duplicate.class::isInstance).hasSize(INSTANCES - 1);

        Document stored = storedOrder();
        assertThat(stored.getList("history", Document.class)).hasSize(1);
        assertThat(stored.get("outbox", Document.class).getString("status")).isEqualTo("PUBLISHED");
        // A duplicate may republish the pending event before the winner marks it: always the same eventId.
        assertThat(published).isNotEmpty().allMatch(event -> event.sourceEventId().equals("EVT-1"));
        assertThat(published.stream().map(OrderProcessedEvent::eventId).distinct()).hasSize(1);
    }

    @RepeatedTest(5)
    void revisionsArrivingAtTheSameTimeKeepTheNewest() throws Exception {
        List<ProcessingOutcome> outcomes = inParallel(IntStream.rangeClosed(1, INSTANCES)
                .mapToObj(version -> (Callable<ProcessingOutcome>) () -> useCase.process(submission("EVT-" + version, version)))
                .toList());

        assertThat(outcomes).allMatch(outcome -> outcome instanceof ProcessingOutcome.Processed
                || outcome instanceof ProcessingOutcome.Stale);

        Document stored = storedOrder();
        assertThat(stored.getLong("eventVersion")).isEqualTo(INSTANCES);
        assertThat(stored.getString("eventId")).isEqualTo("EVT-" + INSTANCES);
        assertThat(stored.get("outbox", Document.class).getString("eventId")).isEqualTo(published.stream()
                .filter(event -> event.sourceEventId().equals("EVT-" + INSTANCES))
                .findFirst().orElseThrow().eventId());
    }

    @Test
    void olderRevisionArrivingLateIsIgnored() {
        useCase.process(submission("EVT-2", 2));

        ProcessingOutcome late = useCase.process(submission("EVT-1", 1));

        assertThat(late).isEqualTo(new ProcessingOutcome.Stale(2));
        Document stored = storedOrder();
        assertThat(stored.getLong("eventVersion")).isEqualTo(2);
        assertThat(stored.getList("history", Document.class)).hasSize(1);
        assertThat(published).extracting(OrderProcessedEvent::sourceEventId).containsExactly("EVT-2");
    }

    private Document storedOrder() {
        assertThat(orders.countDocuments()).isEqualTo(1);
        return orders.find(eq("_id", ORDER_ID)).first();
    }

    private static OrderSubmission submission(String eventId, long eventVersion) {
        return new OrderSubmission(eventId, BigDecimal.valueOf(eventVersion), "2026-09-18T15:42:10Z", ORDER_ID, "MX",
                "MXN", "CLI-99821", "C1", List.of(
                        new OrderSubmission.Item("PRD-001", new BigDecimal("24"), new BigDecimal("35.5")),
                        new OrderSubmission.Item("PRD-008", new BigDecimal("12"), new BigDecimal("82.0"))));
    }

    // The latch releases every task at once, so they really compete for the same document.
    private static <T> List<T> inParallel(List<Callable<T>> tasks) throws Exception {
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(tasks.size())) {
            List<Future<T>> futures = tasks.stream()
                    .map(task -> executor.submit(() -> {
                        start.await();
                        return task.call();
                    }))
                    .toList();
            start.countDown();
            var results = new ArrayList<T>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
