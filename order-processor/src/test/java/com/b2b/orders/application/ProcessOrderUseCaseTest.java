package com.b2b.orders.application;

import static com.b2b.orders.domain.TestData.blockedClient;
import static com.b2b.orders.domain.TestData.client;
import static com.b2b.orders.domain.TestData.product;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.ProcessingOutcome.DeadLetter;
import com.b2b.orders.application.port.CatalogFailure;
import com.b2b.orders.application.port.CatalogUnavailableException;
import com.b2b.orders.application.port.ClientCatalog;
import com.b2b.orders.application.port.ProductCatalog;
import com.b2b.orders.domain.OrderEvaluator;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.ClientSnapshot.Segment;
import com.b2b.orders.domain.model.ClientSnapshot.TaxRegime;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Money;
import com.b2b.orders.domain.model.ProductSnapshot;
import com.b2b.orders.domain.model.ProductSnapshot.TaxCategory;
import com.b2b.orders.domain.model.RejectionCode;
import com.b2b.orders.domain.model.Violation;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import com.b2b.orders.domain.validation.OrderSubmission;
import com.b2b.orders.domain.validation.OrderValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ProcessOrderUseCaseTest {

    private static final String ORDER_ID = "ORD-MX-000147";
    private static final ClientSnapshot WHOLESALE_CLIENT =
            client("CLI-99821", Market.MX, Segment.WHOLESALE, TaxRegime.GENERAL);

    private final Map<String, ClientSnapshot> clients = new HashMap<>(Map.of(WHOLESALE_CLIENT.clientId(), WHOLESALE_CLIENT));
    private final Map<String, ProductSnapshot> products = new HashMap<>(Map.of(
            "PRD-001", product("PRD-001", TaxCategory.STANDARD),
            "PRD-008", product("PRD-008", TaxCategory.STANDARD)));
    private CatalogFailure catalogFailure;
    private final AtomicInteger lookups = new AtomicInteger();

    private final InMemoryOrderRepository repository = new InMemoryOrderRepository();
    private final RecordingPublisher publisher = new RecordingPublisher();
    private final Clock clock = Clock.fixed(Instant.parse("2026-09-18T15:42:11.123456Z"), ZoneOffset.UTC);

    private final ClientCatalog clientCatalog = clientId -> {
        lookups.incrementAndGet();
        return Optional.ofNullable(clients.get(clientId));
    };
    private final ProductCatalog productCatalog = (productId, market) -> {
        lookups.incrementAndGet();
        if (catalogFailure != null) {
            throw new CatalogUnavailableException(catalogFailure);
        }
        return Optional.ofNullable(products.get(productId));
    };

    private final ProcessOrderUseCase useCase = new ProcessOrderUseCase(
            new OrderValidator(),
            new CatalogLoader(clientCatalog, productCatalog, Duration.ofSeconds(5), 8),
            new OrderEvaluator(new EligibilityPolicy(), new OrderPricer(new TaxPolicy(), new DiscountPolicy())),
            repository,
            new OutboxDelivery(publisher, repository),
            clock);

    private static OrderSubmission submission(String eventId, long eventVersion) {
        return new OrderSubmission(eventId, BigDecimal.valueOf(eventVersion), "2026-09-18T15:42:10Z", ORDER_ID, "MX",
                "MXN", "CLI-99821", "C1", List.of(
                        new OrderSubmission.Item("PRD-001", new BigDecimal("24"), new BigDecimal("35.5")),
                        new OrderSubmission.Item("PRD-008", new BigDecimal("12"), new BigDecimal("82.0"))));
    }

    private InMemoryOrderRepository.Entry stored() {
        return repository.entry(ORDER_ID);
    }

    @Nested
    class BusinessOutcomes {

        @Test
        void approvedOrderIsSavedThenPublishedAndMarkedAsPublished() {
            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Processed(OrderStatus.APPROVED));
            assertThat(stored().order().status()).isEqualTo(OrderStatus.APPROVED);
            assertThat(stored().published()).isTrue();
            assertThat(publisher.published).singleElement().satisfies(event -> {
                assertThat(event.eventId()).isEqualTo(ProcessedEventId.from("EVT-1"));
                assertThat(event.sourceEventId()).isEqualTo("EVT-1");
                assertThat(event.totals().grandTotal()).isEqualTo(Money.of("2100.11"));
                assertThat(event.reason()).isNull();
                assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-09-18T15:42:11.123Z"));
            });
        }

        @Test
        void ineligibleOrderIsRejectedAndPublishedWithItsReasons() {
            clients.put("CLI-99821", blockedClient("CLI-99821", Market.MX));

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Processed(OrderStatus.REJECTED));
            assertThat(publisher.published).singleElement().satisfies(event -> {
                assertThat(event.totals()).isNull();
                assertThat(event.reason().violations()).extracting(Violation::code)
                        .containsExactly(RejectionCode.CLIENT_BLOCKED);
            });
        }

        @Test
        void unknownClientAndProductAreRejectionsNotFailures() {
            clients.clear();
            products.remove("PRD-008");

            useCase.process(submission("EVT-1", 1));

            assertThat(publisher.published).singleElement().satisfies(event ->
                    assertThat(event.reason().violations()).extracting(Violation::code)
                            .containsExactly(RejectionCode.CLIENT_NOT_FOUND, RejectionCode.PRODUCT_NOT_FOUND));
        }
    }

    @Nested
    class Failures {

        @Test
        void invalidOrderGoesToTheDeadLetterTopicWithoutLookupsOrSaving() {
            OrderSubmission noItems = new OrderSubmission("EVT-1", BigDecimal.ONE, null, ORDER_ID, "MX", "MXN",
                    "CLI-99821", null, List.of());

            ProcessingOutcome outcome = useCase.process(noItems);

            assertThat(outcome).isInstanceOfSatisfying(DeadLetter.class, deadLetter -> {
                assertThat(deadLetter.category()).isEqualTo(ErrorCategory.VALIDATION);
                assertThat(deadLetter.cause()).contains("items");
            });
            assertThat(lookups).hasValue(0);
            assertThat(stored()).isNull();
        }

        @Test
        void transientLookupFailureLeavesTheOrderInTechnicalFailureWithoutPublishing() {
            catalogFailure = CatalogFailure.transientFailure("products-api responded 503 (3 attempts)", 3);

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new DeadLetter(ErrorCategory.EXTERNAL_TRANSIENT,
                    "products-api responded 503 (3 attempts)", 3));
            assertThat(stored().order().status()).isEqualTo(OrderStatus.TECHNICAL_FAILURE);
            assertThat(stored().outbox()).isNull();
            assertThat(publisher.published).isEmpty();
        }

        @Test
        void permanentLookupFailureIsReportedAsSuch() {
            catalogFailure = CatalogFailure.permanentFailure("products-api responded 400", 1);

            assertThat(useCase.process(submission("EVT-1", 1)))
                    .isEqualTo(new DeadLetter(ErrorCategory.EXTERNAL_PERMANENT, "products-api responded 400", 1));
        }

        @Test
        void retryOfTheSameEventAfterATechnicalFailureCompletesTheOrder() {
            catalogFailure = CatalogFailure.transientFailure("products-api responded 503", 3);
            useCase.process(submission("EVT-1", 1));
            catalogFailure = null;

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Processed(OrderStatus.APPROVED));
            assertThat(publisher.published).hasSize(1);
        }

        @Test
        void technicalFailureOfANewRevisionKeepsThePreviousPendingEvent() {
            publisher.failing = true;
            useCase.process(submission("EVT-1", 1));
            catalogFailure = CatalogFailure.transientFailure("products-api responded 503", 3);

            useCase.process(submission("EVT-2", 2));

            assertThat(stored().order().status()).isEqualTo(OrderStatus.TECHNICAL_FAILURE);
            assertThat(stored().outbox().sourceEventId()).isEqualTo("EVT-1");
            assertThat(stored().published()).isFalse();
        }
    }

    @Nested
    class Idempotency {

        @Test
        void duplicateEventHasNoNewEffect() {
            useCase.process(submission("EVT-1", 1));

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Duplicate());
            assertThat(repository.saves).isEqualTo(1);
            assertThat(publisher.published).hasSize(1);
        }

        @Test
        void duplicateOfAnEventStillPendingRepublishesTheSameEvent() {
            publisher.failing = true;
            useCase.process(submission("EVT-1", 1));
            OrderProcessedEvent pending = stored().outbox();
            publisher.failing = false;

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Duplicate());
            assertThat(publisher.published).containsExactly(pending);
            assertThat(stored().published()).isTrue();
        }

        @Test
        void olderRevisionArrivingLateIsIgnored() {
            useCase.process(submission("EVT-2", 2));

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Stale(2));
            assertThat(stored().order().order().eventId()).isEqualTo("EVT-2");
        }

        @Test
        void sameRevisionFromAnotherEventIsAConflictAndKeepsTheFirst() {
            useCase.process(submission("EVT-1", 1));

            ProcessingOutcome outcome = useCase.process(submission("EVT-OTHER", 1));

            assertThat(outcome).isInstanceOfSatisfying(DeadLetter.class, deadLetter -> {
                assertThat(deadLetter.category()).isEqualTo(ErrorCategory.VERSION_CONFLICT);
                assertThat(deadLetter.cause()).contains("EVT-1");
            });
            assertThat(stored().order().order().eventId()).isEqualTo("EVT-1");
        }

        @Test
        void newerRevisionReplacesTheResultAndIsPublished() {
            useCase.process(submission("EVT-1", 1));
            clients.put("CLI-99821", blockedClient("CLI-99821", Market.MX));

            ProcessingOutcome outcome = useCase.process(submission("EVT-2", 2));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Processed(OrderStatus.REJECTED));
            assertThat(publisher.published).extracting(OrderProcessedEvent::status)
                    .containsExactly(OrderStatus.APPROVED, OrderStatus.REJECTED);
        }

        @Test
        void whenAnotherInstanceSavesTheSameEventFirstTheResultIsADuplicate() {
            repository.beforeNextSave(() -> useCase.process(submission("EVT-1", 1)));

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Duplicate());
            assertThat(repository.saves).isEqualTo(1);
        }

        @Test
        void whenAnotherInstanceSavesTheSameRevisionFirstTheResultIsAConflict() {
            repository.beforeNextSave(() -> useCase.process(submission("EVT-OTHER", 1)));

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isInstanceOfSatisfying(DeadLetter.class, deadLetter ->
                    assertThat(deadLetter.category()).isEqualTo(ErrorCategory.VERSION_CONFLICT));
            assertThat(stored().order().order().eventId()).isEqualTo("EVT-OTHER");
        }
    }

    @Nested
    class Outbox {

        @Test
        void publicationFailureKeepsTheEventPendingAndTheOrderProcessed() {
            publisher.failing = true;

            ProcessingOutcome outcome = useCase.process(submission("EVT-1", 1));

            assertThat(outcome).isEqualTo(new ProcessingOutcome.Processed(OrderStatus.APPROVED));
            assertThat(stored().published()).isFalse();
            assertThat(stored().publishFailures()).isEqualTo(1);
        }

        @Test
        void relayPublishesPendingEventsOnceTheyAreOldEnough() {
            publisher.failing = true;
            useCase.process(submission("EVT-1", 1));
            publisher.failing = false;

            var tooSoon = new OutboxRelay(repository, new OutboxDelivery(publisher, repository), clock,
                    Duration.ofSeconds(10), 100);
            var later = new OutboxRelay(repository, new OutboxDelivery(publisher, repository),
                    Clock.offset(clock, Duration.ofSeconds(11)), Duration.ofSeconds(10), 100);

            assertThat(tooSoon.publishPending()).isZero();
            assertThat(later.publishPending()).isEqualTo(1);
            assertThat(later.publishPending()).isZero();
            assertThat(publisher.published).singleElement()
                    .extracting(OrderProcessedEvent::eventId).isEqualTo(ProcessedEventId.from("EVT-1"));
        }

        @Test
        void relayStopsAtTheFirstFailure() {
            publisher.failing = true;
            useCase.process(submission("EVT-1", 1));
            var relay = new OutboxRelay(repository, new OutboxDelivery(publisher, repository),
                    Clock.offset(clock, Duration.ofMinutes(1)), Duration.ofSeconds(10), 100);

            assertThat(relay.publishPending()).isZero();
            assertThat(stored().publishFailures()).isEqualTo(2);
        }
    }
}
