package com.b2b.orders.infrastructure.config;

import com.b2b.orders.application.OutboxRelay;
import com.b2b.orders.application.ProcessOrderUseCase;
import com.b2b.orders.infrastructure.http.ClientsApiClient;
import com.b2b.orders.infrastructure.http.HttpLookup;
import com.b2b.orders.infrastructure.http.ProductsApiClient;
import com.b2b.orders.infrastructure.kafka.KafkaProcessedOrderPublisher;
import com.b2b.orders.infrastructure.kafka.OrderCreatedListener;
import com.b2b.orders.infrastructure.kafka.OrderMessageJson;
import com.b2b.orders.infrastructure.kafka.OutboxRelayScheduler;
import com.b2b.orders.infrastructure.mongo.MongoOrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.core.KafkaTemplate;

@Configuration(proxyBeanMethods = false)
class AdaptersConfig {

    @Bean
    OrderMessageJson orderMessageJson() {
        return new OrderMessageJson();
    }

    @Bean
    ClientsApiClient clientsApiClient(OrderProcessorProperties properties, ObjectMapper json) {
        return new ClientsApiClient(properties.clientsApi().baseUrl(),
                httpLookup("clients-api", properties.http(), json));
    }

    @Bean
    ProductsApiClient productsApiClient(OrderProcessorProperties properties, ObjectMapper json) {
        return new ProductsApiClient(properties.productsApi().baseUrl(),
                httpLookup("products-api", properties.http(), json));
    }

    @Bean
    MongoOrderRepository orderRepository(MongoTemplate mongo, Clock clock) {
        var repository = new MongoOrderRepository(mongo.getCollection(MongoOrderRepository.COLLECTION), clock);
        repository.createIndexes();
        return repository;
    }

    @Bean
    KafkaProcessedOrderPublisher processedOrderPublisher(KafkaTemplate<String, byte[]> kafka, OrderMessageJson json,
            OrderProcessorProperties properties) {
        return new KafkaProcessedOrderPublisher(kafka, json, properties.topics().processed(),
                properties.outbox().publishTimeout());
    }

    @Bean
    OrderCreatedListener orderCreatedListener(ProcessOrderUseCase useCase, OrderMessageJson json) {
        return new OrderCreatedListener(useCase, json);
    }

    @Bean
    OutboxRelayScheduler outboxRelayScheduler(OutboxRelay relay) {
        return new OutboxRelayScheduler(relay);
    }

    private static HttpLookup httpLookup(String service, OrderProcessorProperties.Http http, ObjectMapper json) {
        var retryPolicy = new HttpLookup.RetryPolicy(http.maxAttempts(), http.initialBackoff(), http.maxRetryAfter());
        return HttpLookup.create(service, http.connectTimeout(), http.readTimeout(), retryPolicy, json);
    }
}
