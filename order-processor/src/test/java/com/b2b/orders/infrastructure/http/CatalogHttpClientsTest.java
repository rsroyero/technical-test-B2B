package com.b2b.orders.infrastructure.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.application.port.CatalogFailure;
import com.b2b.orders.application.port.CatalogUnavailableException;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class CatalogHttpClientsTest {

    @RegisterExtension
    static final WireMockExtension api = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static final String CLIENT_PATH = "/clients/CLI-99821";
    private static final String CLIENT_JSON = """
            {"clientId":"CLI-99821","name":"Distribuidora Norte","status":"ACTIVE",
             "segment":"WHOLESALE","taxRegime":"GENERAL","market":"MX"}""";

    private static final HttpLookup.RetryPolicy FAST_RETRIES =
            new HttpLookup.RetryPolicy(3, Duration.ofMillis(10), Duration.ofMillis(100));

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(2);

    private static HttpLookup lookup(String service, Duration readTimeout) {
        return HttpLookup.create(service, Duration.ofMillis(300), readTimeout, FAST_RETRIES, new ObjectMapper());
    }

    private static ClientsApiClient clients(URI baseUrl, Duration readTimeout) {
        return new ClientsApiClient(baseUrl, lookup("clients-api", readTimeout));
    }

    private final ClientsApiClient clients = clients(URI.create(api.baseUrl()), READ_TIMEOUT);
    private final ProductsApiClient products =
            new ProductsApiClient(URI.create(api.baseUrl()), lookup("products-api", READ_TIMEOUT));

    private static ResponseDefinitionBuilder problem(int status, String code) {
        return aResponse().withStatus(status)
                .withHeader("Content-Type", "application/problem+json")
                .withBody("{\"type\":\"about:blank\",\"status\":" + status + ",\"code\":\"" + code + "\"}");
    }

    private static void assertFailure(ThrowingCallable call, CatalogFailure.Kind kind, String cause, int attempts) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CatalogUnavailableException.class, e -> {
            assertThat(e.failure().kind()).isEqualTo(kind);
            assertThat(e.failure().cause()).contains(cause);
            assertThat(e.failure().attempts()).isEqualTo(attempts);
        });
    }

    private static void assertRequests(int count, String path) {
        api.verify(count, getRequestedFor(urlPathEqualTo(path)));
    }

    @Nested
    class SuccessfulLookups {

        @Test
        void clientIsMappedToItsSnapshot() {
            api.stubFor(get(CLIENT_PATH).willReturn(okJson(CLIENT_JSON)));

            assertThat(clients.find("CLI-99821")).contains(new ClientSnapshot("CLI-99821", "Distribuidora Norte",
                    ClientSnapshot.Status.ACTIVE, ClientSnapshot.Segment.WHOLESALE, ClientSnapshot.TaxRegime.GENERAL,
                    Market.MX));
        }

        @Test
        void productIsLookedUpInTheMarketOfTheOrder() {
            api.stubFor(get("/products/PRD-001?market=CO").willReturn(okJson("""
                    {"productId":"PRD-001","name":"Cuaderno","sku":"SKU-1","status":"ACTIVE","taxCategory":"REDUCED"}""")));

            assertThat(products.find("PRD-001", Market.CO)).contains(new ProductSnapshot("PRD-001", "Cuaderno", "SKU-1",
                    ProductSnapshot.Status.ACTIVE, ProductSnapshot.TaxCategory.REDUCED));
        }
    }

    @Nested
    class NotFound {

        @Test
        void notFoundWithTheBusinessCodeIsAnEmptyResultWithoutRetries() {
            api.stubFor(get(CLIENT_PATH).willReturn(problem(404, "CLIENT_NOT_FOUND")));

            assertThat(clients.find("CLI-99821")).isEmpty();
            assertRequests(1, CLIENT_PATH);
        }

        @Test
        void notFoundWithoutTheBusinessCodeIsAPermanentFailure() {
            api.stubFor(get(CLIENT_PATH).willReturn(aResponse().withStatus(404).withBody("404 page not found")));

            assertFailure(() -> clients.find("CLI-99821"), CatalogFailure.Kind.PERMANENT,
                    "clients-api responded 404 without code CLIENT_NOT_FOUND", 1);
        }
    }

    @Nested
    class Retries {

        @Test
        void transientErrorsAreRetriedUntilTheLookupSucceeds() {
            api.stubFor(get(CLIENT_PATH).inScenario("flaky").whenScenarioStateIs(STARTED)
                    .willReturn(problem(503, "SERVICE_UNAVAILABLE")).willSetStateTo("second"));
            api.stubFor(get(CLIENT_PATH).inScenario("flaky").whenScenarioStateIs("second")
                    .willReturn(problem(500, "INTERNAL_ERROR")).willSetStateTo("third"));
            api.stubFor(get(CLIENT_PATH).inScenario("flaky").whenScenarioStateIs("third")
                    .willReturn(okJson(CLIENT_JSON)));

            assertThat(clients.find("CLI-99821")).isPresent();
            assertRequests(3, CLIENT_PATH);
        }

        @Test
        void exhaustedRetriesAreATransientFailure() {
            api.stubFor(get(CLIENT_PATH).willReturn(problem(503, "SERVICE_UNAVAILABLE")));

            assertFailure(() -> clients.find("CLI-99821"), CatalogFailure.Kind.TRANSIENT,
                    "clients-api responded 503 (3 attempts)", 3);
            assertRequests(3, CLIENT_PATH);
        }

        @Test
        void rateLimitWaitsForRetryAfterUpToTheConfiguredMaximum() {
            api.stubFor(get(CLIENT_PATH).inScenario("limited").whenScenarioStateIs(STARTED)
                    .willReturn(problem(429, "RATE_LIMITED").withHeader("Retry-After", "1")).willSetStateTo("open"));
            api.stubFor(get(CLIENT_PATH).inScenario("limited").whenScenarioStateIs("open")
                    .willReturn(okJson(CLIENT_JSON)));

            long start = System.nanoTime();
            assertThat(clients.find("CLI-99821")).isPresent();

            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            assertThat(elapsed).isGreaterThanOrEqualTo(Duration.ofMillis(100)).isLessThan(Duration.ofMillis(900));
        }

        @Test
        void slowResponsesTimeOutAndAreRetried() {
            api.stubFor(get(CLIENT_PATH).willReturn(okJson(CLIENT_JSON).withFixedDelay(1000)));
            ClientsApiClient impatient = clients(URI.create(api.baseUrl()), Duration.ofMillis(300));

            assertFailure(() -> impatient.find("CLI-99821"), CatalogFailure.Kind.TRANSIENT,
                    "clients-api did not respond", 3);
        }

        @Test
        void refusedConnectionsAreTransient() throws IOException {
            int closedPort;
            try (var socket = new ServerSocket(0)) {
                closedPort = socket.getLocalPort();
            }

            assertFailure(() -> clients(URI.create("http://localhost:" + closedPort), READ_TIMEOUT).find("CLI-99821"),
                    CatalogFailure.Kind.TRANSIENT, "clients-api did not respond", 3);
        }
    }

    @Nested
    class PermanentFailures {

        @Test
        void otherClientErrorsAreNotRetried() {
            api.stubFor(get(CLIENT_PATH).willReturn(problem(400, "INVALID_PARAMETER")));

            assertFailure(() -> clients.find("CLI-99821"), CatalogFailure.Kind.PERMANENT,
                    "clients-api responded 400", 1);
            assertRequests(1, CLIENT_PATH);
        }

        @Test
        void unknownEnumValueBreaksTheContract() {
            api.stubFor(get(CLIENT_PATH).willReturn(okJson(CLIENT_JSON.replace("WHOLESALE", "VIP"))));

            assertFailure(() -> clients.find("CLI-99821"), CatalogFailure.Kind.PERMANENT,
                    "clients-api response does not match its contract: segment has an unknown value", 1);
        }

        @Test
        void missingFieldBreaksTheContract() {
            api.stubFor(get(CLIENT_PATH).willReturn(okJson(CLIENT_JSON.replace("\"market\":\"MX\"", "\"x\":1"))));

            assertFailure(() -> clients.find("CLI-99821"), CatalogFailure.Kind.PERMANENT,
                    "market is missing or is not a string", 1);
        }

        @Test
        void bodyThatIsNotJsonBreaksTheContract() {
            api.stubFor(get(CLIENT_PATH).willReturn(aResponse().withStatus(200).withBody("<html>")));

            assertFailure(() -> clients.find("CLI-99821"), CatalogFailure.Kind.PERMANENT,
                    "clients-api returned a body that is not JSON", 1);
        }
    }
}
