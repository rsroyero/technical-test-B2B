package com.b2b.orders.application.port;

import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductSnapshot;
import java.util.Optional;

public interface ProductCatalog {

    Optional<ProductSnapshot> find(String productId, Market market);
}
