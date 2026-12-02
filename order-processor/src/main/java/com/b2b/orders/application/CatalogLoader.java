package com.b2b.orders.application;

import static com.b2b.orders.application.port.CatalogFailure.transientFailure;

import com.b2b.orders.application.port.CatalogUnavailableException;
import com.b2b.orders.application.port.ClientCatalog;
import com.b2b.orders.application.port.ProductCatalog;
import com.b2b.orders.domain.model.CatalogData;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.ProductSnapshot;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.MDC;

public final class CatalogLoader {

    private final ClientCatalog clients;
    private final ProductCatalog products;
    private final Duration deadline;
    private final int maxConcurrentLookups;

    public CatalogLoader(ClientCatalog clients, ProductCatalog products, Duration deadline, int maxConcurrentLookups) {
        this.clients = clients;
        this.products = products;
        this.deadline = deadline;
        this.maxConcurrentLookups = maxConcurrentLookups;
    }

    public CatalogData load(Order order) {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            var lookups = new Lookups(executor, new Semaphore(maxConcurrentLookups), MDC.getCopyOfContextMap());
            CompletableFuture<Optional<ClientSnapshot>> client = lookups.start(() -> clients.find(order.clientId()));
            List<CompletableFuture<Optional<ProductSnapshot>>> productLookups = order.items().stream()
                    .map(item -> lookups.start(() -> products.find(item.productId(), order.market())))
                    .toList();

            lookups.awaitAllOrFirstFailure(deadline);

            return new CatalogData(client.join(), productLookups.stream()
                    .map(CompletableFuture::join)
                    .flatMap(Optional::stream)
                    .collect(Collectors.toMap(ProductSnapshot::productId, Function.identity())));
        } finally {
            executor.shutdownNow();
        }
    }

    private static final class Lookups {

        private final ExecutorService executor;
        private final Semaphore permits;
        private final Map<String, String> logContext;
        private final List<CompletableFuture<?>> started = new ArrayList<>();
        private final CompletableFuture<Void> firstFailure = new CompletableFuture<>();

        Lookups(ExecutorService executor, Semaphore permits, Map<String, String> logContext) {
            this.executor = executor;
            this.permits = permits;
            this.logContext = logContext;
        }

        <T> CompletableFuture<T> start(Supplier<T> lookup) {
            CompletableFuture<T> future = CompletableFuture.supplyAsync(() -> runLimited(lookup), executor);
            future.whenComplete((result, error) -> {
                if (error != null) {
                    firstFailure.completeExceptionally(error);
                }
            });
            started.add(future);
            return future;
        }

        private <T> T runLimited(Supplier<T> lookup) {
            if (logContext != null) {
                MDC.setContextMap(logContext);
            }
            try {
                permits.acquire();
                try {
                    return lookup.get();
                } finally {
                    permits.release();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CatalogUnavailableException(transientFailure("lookup interrupted", 1));
            } finally {
                MDC.clear();
            }
        }

        void awaitAllOrFirstFailure(Duration deadline) {
            CompletableFuture<Void> all = CompletableFuture.allOf(started.toArray(new CompletableFuture<?>[0]));
            try {
                CompletableFuture.anyOf(all, firstFailure).get(deadline.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                throw new CatalogUnavailableException(
                        transientFailure("catalog lookups did not finish within " + deadline.toMillis() + " ms", 1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CatalogUnavailableException(transientFailure("interrupted while waiting for lookups", 1));
            } catch (ExecutionException e) {
                throw rootCause(e);
            }
        }

        private static RuntimeException rootCause(Throwable error) {
            Throwable cause = error;
            while ((cause instanceof ExecutionException || cause instanceof CompletionException)
                    && cause.getCause() != null) {
                cause = cause.getCause();
            }
            return cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause);
        }
    }
}
