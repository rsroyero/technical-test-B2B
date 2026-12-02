package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.ResponseContractException.oneOf;
import static com.b2b.orders.infrastructure.http.ResponseContractException.requireObject;
import static com.b2b.orders.infrastructure.http.ResponseContractException.text;

import com.b2b.orders.application.port.ClientCatalog;
import com.b2b.orders.domain.model.ClientSnapshot;
import com.b2b.orders.domain.model.Market;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Optional;
import org.springframework.web.util.UriComponentsBuilder;

public final class ClientsApiClient implements ClientCatalog {

    private final URI baseUrl;
    private final HttpLookup lookup;

    public ClientsApiClient(URI baseUrl, HttpLookup lookup) {
        this.baseUrl = baseUrl;
        this.lookup = lookup;
    }

    @Override
    public Optional<ClientSnapshot> find(String clientId) {
        URI uri = UriComponentsBuilder.fromUri(baseUrl)
                .path("/clients/{clientId}")
                .buildAndExpand(clientId)
                .encode()
                .toUri();
        return lookup.get(uri, "CLIENT_NOT_FOUND", ClientsApiClient::toClient);
    }

    private static ClientSnapshot toClient(JsonNode body) {
        requireObject(body);
        return new ClientSnapshot(
                text(body, "clientId"),
                text(body, "name"),
                oneOf(ClientSnapshot.Status.class, body, "status"),
                oneOf(ClientSnapshot.Segment.class, body, "segment"),
                oneOf(ClientSnapshot.TaxRegime.class, body, "taxRegime"),
                oneOf(Market.class, body, "market"));
    }
}
