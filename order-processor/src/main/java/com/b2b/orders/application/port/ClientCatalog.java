package com.b2b.orders.application.port;

import com.b2b.orders.domain.model.ClientSnapshot;
import java.util.Optional;

public interface ClientCatalog {

    Optional<ClientSnapshot> find(String clientId);
}
