package com.b2b.orders.application;

import com.b2b.orders.application.ProcessingOutcome.DeadLetter;
import com.b2b.orders.application.port.CatalogFailure;
import com.b2b.orders.application.port.CatalogUnavailableException;
import com.b2b.orders.application.port.OrderRepository;
import com.b2b.orders.application.port.OrderRepository.SaveResult;
import com.b2b.orders.application.port.StoredOrder;
import com.b2b.orders.domain.OrderEvaluator;
import com.b2b.orders.domain.model.CatalogData;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.validation.InvalidOrderException;
import com.b2b.orders.domain.validation.OrderSubmission;
import com.b2b.orders.domain.validation.OrderValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

public final class ProcessOrderUseCase {

    private static final int MAX_SAVE_ATTEMPTS = 3;

    private final OrderValidator validator;
    private final CatalogLoader catalogLoader;
    private final OrderEvaluator evaluator;
    private final OrderRepository repository;
    private final OutboxDelivery delivery;
    private final Clock clock;

    public ProcessOrderUseCase(OrderValidator validator, CatalogLoader catalogLoader, OrderEvaluator evaluator,
            OrderRepository repository, OutboxDelivery delivery, Clock clock) {
        this.validator = validator;
        this.catalogLoader = catalogLoader;
        this.evaluator = evaluator;
        this.repository = repository;
        this.delivery = delivery;
        this.clock = clock;
    }

    public ProcessingOutcome process(OrderSubmission submission) {
        Order order;
        try {
            order = validator.validate(submission);
        } catch (InvalidOrderException e) {
            return new DeadLetter(ErrorCategory.VALIDATION, e.getMessage(), 1);
        }

        Optional<StoredOrder> stored = repository.find(order.orderId());
        if (stored.isPresent()) {
            RevisionCheck check = RevisionCheck.of(order, stored.get());
            if (!check.needsProcessing()) {
                return alreadyProcessed(order, check, stored.get());
            }
        }

        ProcessedOrder processed = decide(order);
        Optional<OrderProcessedEvent> event = Optional.ofNullable(processed.decision())
                .map(decision -> OrderProcessedEvent.of(order, decision, processed.processedAt()));

        if (save(processed, event) instanceof SaveResult.NotApplied(StoredOrder current)) {
            return alreadyProcessed(order, RevisionCheck.of(order, current), current);
        }
        event.ifPresent(delivery::deliver);
        return outcomeOf(processed);
    }

    // Two revisions creating the same order at once: the older one may insert first, and the newer one then
    // collides with it although it should replace it. Once the document exists the conditional update applies.
    private SaveResult save(ProcessedOrder processed, Optional<OrderProcessedEvent> event) {
        SaveResult result = repository.saveIfNewer(processed, event);
        for (int attempt = 1; attempt < MAX_SAVE_ATTEMPTS && stillNewer(processed.order(), result); attempt++) {
            result = repository.saveIfNewer(processed, event);
        }
        return result;
    }

    private static boolean stillNewer(Order order, SaveResult result) {
        return result instanceof SaveResult.NotApplied(StoredOrder current)
                && RevisionCheck.of(order, current).needsProcessing();
    }

    private ProcessedOrder decide(Order order) {
        try {
            CatalogData catalog = catalogLoader.load(order);
            return ProcessedOrder.decided(order, evaluator.evaluate(order, catalog), now());
        } catch (CatalogUnavailableException e) {
            return ProcessedOrder.failed(order, e.failure(), now());
        }
    }

    // BSON dates keep milliseconds: a republished event must carry exactly the same occurredAt.
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private ProcessingOutcome alreadyProcessed(Order order, RevisionCheck check, StoredOrder stored) {
        return switch (check) {
            case DUPLICATE -> {
                stored.pendingEvent().ifPresent(delivery::deliver);
                yield new ProcessingOutcome.Duplicate();
            }
            case STALE -> new ProcessingOutcome.Stale(stored.eventVersion());
            case CONFLICT -> new DeadLetter(ErrorCategory.VERSION_CONFLICT,
                    "Revision %d of order %s was already processed from event %s"
                            .formatted(order.eventVersion(), order.orderId(), stored.eventId()),
                    1);
            case NEWER, RETRY_AFTER_TECHNICAL_FAILURE ->
                    throw new IllegalStateException("Order " + order.orderId() + " changed while it was being saved");
        };
    }

    private static ProcessingOutcome outcomeOf(ProcessedOrder processed) {
        CatalogFailure failure = processed.failure();
        if (failure == null) {
            return new ProcessingOutcome.Processed(processed.status());
        }
        ErrorCategory category = failure.kind() == CatalogFailure.Kind.TRANSIENT
                ? ErrorCategory.EXTERNAL_TRANSIENT
                : ErrorCategory.EXTERNAL_PERMANENT;
        return new DeadLetter(category, failure.cause(), failure.attempts());
    }
}
