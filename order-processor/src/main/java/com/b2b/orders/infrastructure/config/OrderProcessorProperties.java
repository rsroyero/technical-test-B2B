package com.b2b.orders.infrastructure.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("orders")
public record OrderProcessorProperties(
        Topics topics,
        Api clientsApi,
        Api productsApi,
        Http http,
        Lookup lookup,
        Outbox outbox,
        Persistence persistence) {

    public record Topics(String input, String processed, String deadLetter, int partitions, short replicas) {
    }

    public record Api(URI baseUrl) {
    }

    public record Http(Duration connectTimeout, Duration readTimeout, int maxAttempts, Duration initialBackoff,
            Duration maxRetryAfter) {
    }

    public record Lookup(Duration deadline, int maxConcurrent) {
    }

    public record Outbox(Duration relayInterval, Duration minAge, int batchSize, Duration publishTimeout) {
    }

    public record Persistence(int maxRetries, Duration initialBackoff, Duration maxBackoff) {
    }
}
