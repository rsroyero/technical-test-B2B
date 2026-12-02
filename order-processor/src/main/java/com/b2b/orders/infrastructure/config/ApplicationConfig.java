package com.b2b.orders.infrastructure.config;

import com.b2b.orders.application.CatalogLoader;
import com.b2b.orders.application.OutboxDelivery;
import com.b2b.orders.application.OutboxRelay;
import com.b2b.orders.application.ProcessOrderUseCase;
import com.b2b.orders.application.port.ClientCatalog;
import com.b2b.orders.application.port.OrderRepository;
import com.b2b.orders.application.port.ProcessedOrderPublisher;
import com.b2b.orders.application.port.ProductCatalog;
import com.b2b.orders.domain.OrderEvaluator;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import com.b2b.orders.domain.validation.OrderValidator;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ApplicationConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    OrderEvaluator orderEvaluator() {
        return new OrderEvaluator(new EligibilityPolicy(), new OrderPricer(new TaxPolicy(), new DiscountPolicy()));
    }

    @Bean
    CatalogLoader catalogLoader(ClientCatalog clients, ProductCatalog products, OrderProcessorProperties properties) {
        return new CatalogLoader(clients, products, properties.lookup().deadline(), properties.lookup().maxConcurrent());
    }

    @Bean
    OutboxDelivery outboxDelivery(ProcessedOrderPublisher publisher, OrderRepository repository) {
        return new OutboxDelivery(publisher, repository);
    }

    @Bean
    ProcessOrderUseCase processOrderUseCase(CatalogLoader catalogLoader, OrderEvaluator evaluator,
            OrderRepository repository, OutboxDelivery delivery, Clock clock) {
        return new ProcessOrderUseCase(new OrderValidator(), catalogLoader, evaluator, repository, delivery, clock);
    }

    @Bean
    OutboxRelay outboxRelay(OrderRepository repository, OutboxDelivery delivery, Clock clock,
            OrderProcessorProperties properties) {
        return new OutboxRelay(repository, delivery, clock, properties.outbox().minAge(),
                properties.outbox().batchSize());
    }
}
