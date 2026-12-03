package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.application.port.CatalogFailure.permanentFailure;
import static com.b2b.orders.application.port.CatalogFailure.transientFailure;

import com.b2b.orders.application.port.CatalogFailure;
import com.b2b.orders.application.port.CatalogUnavailableException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

public final class HttpLookup {

    private static final Logger log = LoggerFactory.getLogger(HttpLookup.class);

    public record RetryPolicy(int maxAttempts, Duration initialBackoff, Duration maxRetryAfter) {
    }

    private final String service;
    private final RestClient restClient;
    private final RetryPolicy retryPolicy;
    private final ObjectMapper json;

    private HttpLookup(String service, RestClient restClient, RetryPolicy retryPolicy, ObjectMapper json) {
        this.service = service;
        this.restClient = restClient;
        this.retryPolicy = retryPolicy;
        this.json = json;
    }

    public static HttpLookup create(String service, Duration connectTimeout, Duration readTimeout,
            RetryPolicy retryPolicy, ObjectMapper json) {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(readTimeout);
        return new HttpLookup(service, RestClient.builder().requestFactory(requestFactory).build(), retryPolicy, json);
    }

    private sealed interface Attempt<T> {

        record Found<T>(T value) implements Attempt<T> {
        }

        record NotFound<T>() implements Attempt<T> {
        }

        record Retryable<T>(String cause, Duration retryAfter) implements Attempt<T> {
        }

        record Failed<T>(String cause) implements Attempt<T> {
        }
    }

    public <T> Optional<T> get(URI uri, String notFoundCode, Function<JsonNode, T> toSnapshot) {
        for (int attempt = 1; ; attempt++) {
            switch (call(uri, notFoundCode, toSnapshot)) {
                case Attempt.Found<T> found -> {
                    return Optional.of(found.value());
                }
                case Attempt.NotFound<T> notFound -> {
                    return Optional.empty();
                }
                case Attempt.Failed<T> failed -> throw unavailable(permanentFailure(failed.cause(), attempt));
                case Attempt.Retryable<T> retryable -> {
                    if (attempt >= retryPolicy.maxAttempts()) {
                        throw unavailable(transientFailure(
                                retryable.cause() + " (" + attempt + " attempts)", attempt));
                    }
                    Duration wait = waitBeforeRetry(attempt, retryable.retryAfter());
                    log.warn("{}; retrying in {} ms (attempt {} of {})", retryable.cause(), wait.toMillis(), attempt,
                            retryPolicy.maxAttempts());
                    pause(wait, attempt);
                }
            }
        }
    }

    private <T> Attempt<T> call(URI uri, String notFoundCode, Function<JsonNode, T> toSnapshot) {
        try {
            return restClient.get()
                    .uri(uri)
                    .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                    .exchange((request, response) -> classify(response, notFoundCode, toSnapshot));
        } catch (ResourceAccessException e) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(e);
            return new Attempt.Retryable<>(service + " did not respond (" + root.getClass().getSimpleName() + ")",
                    Duration.ZERO);
        }
    }

    private <T> Attempt<T> classify(ClientHttpResponse response, String notFoundCode,
            Function<JsonNode, T> toSnapshot) throws IOException {
        int status = response.getStatusCode().value();
        Optional<JsonNode> body = parse(response.getBody().readAllBytes());

        if (status == 200) {
            return body.map(node -> found(node, toSnapshot))
                    .orElseGet(() -> new Attempt.Failed<>(service + " returned a body that is not JSON"));
        }
        if (status == 404) {
            boolean businessNotFound = body.map(node -> node.path("code").asText()).filter(notFoundCode::equals)
                    .isPresent();
            return businessNotFound
                    ? new Attempt.NotFound<>()
                    : new Attempt.Failed<>(service + " responded 404 without code " + notFoundCode);
        }
        if (status == 429 || status >= 500) {
            return new Attempt.Retryable<>(service + " responded " + status, retryAfter(response.getHeaders()));
        }
        return new Attempt.Failed<>(service + " responded " + status);
    }

    private <T> Attempt<T> found(JsonNode body, Function<JsonNode, T> toSnapshot) {
        try {
            return new Attempt.Found<>(toSnapshot.apply(body));
        } catch (ResponseContractException e) {
            return new Attempt.Failed<>(service + " response does not match its contract: " + e.getMessage());
        }
    }

    private Optional<JsonNode> parse(byte[] body) {
        try {
            return Optional.ofNullable(json.readTree(body)).filter(node -> !node.isMissingNode());
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        try {
            String seconds = headers.getFirst(HttpHeaders.RETRY_AFTER);
            return seconds == null ? Duration.ZERO : Duration.ofSeconds(Long.parseLong(seconds.trim()));
        } catch (NumberFormatException e) {
            return Duration.ZERO;
        }
    }

    private Duration waitBeforeRetry(int failedAttempt, Duration retryAfter) {
        if (retryAfter.isPositive()) {
            return retryAfter.compareTo(retryPolicy.maxRetryAfter()) < 0 ? retryAfter : retryPolicy.maxRetryAfter();
        }
        long backoff = retryPolicy.initialBackoff().toMillis() << (failedAttempt - 1);
        return Duration.ofMillis(backoff / 2 + ThreadLocalRandom.current().nextLong(backoff / 2 + 1));
    }

    private void pause(Duration wait, int attempt) {
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable(transientFailure(service + " lookup interrupted", attempt));
        }
    }

    private static CatalogUnavailableException unavailable(CatalogFailure failure) {
        return new CatalogUnavailableException(failure);
    }
}
