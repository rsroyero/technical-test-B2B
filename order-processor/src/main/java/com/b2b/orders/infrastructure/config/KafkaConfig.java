package com.b2b.orders.infrastructure.config;

import com.b2b.orders.infrastructure.kafka.DeadLetterException;
import com.b2b.orders.infrastructure.kafka.DeadLetterHeaders;
import com.b2b.orders.infrastructure.kafka.OrderMessageJson;
import java.time.Clock;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

@Configuration(proxyBeanMethods = false)
class KafkaConfig {

    @Bean
    NewTopic ordersCreatedTopic(OrderProcessorProperties properties) {
        return topic(properties.topics().input(), properties.topics());
    }

    @Bean
    NewTopic ordersProcessedTopic(OrderProcessorProperties properties) {
        return topic(properties.topics().processed(), properties.topics());
    }

    @Bean
    NewTopic deadLetterTopic(OrderProcessorProperties properties) {
        return topic(properties.topics().deadLetter(), properties.topics());
    }

    // Retries re-deliver the same record without moving past it, so the order of revisions is kept.
    // A DeadLetterException is a decision already made: it goes to the DLT without retries.
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, byte[]> kafka, OrderMessageJson json, Clock clock,
            OrderProcessorProperties properties) {
        OrderProcessorProperties.Persistence retries = properties.persistence();
        String deadLetterTopic = properties.topics().deadLetter();

        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, exception) -> new TopicPartition(deadLetterTopic, -1));
        recoverer.excludeHeader(HeadersToAdd.EXCEPTION, HeadersToAdd.EX_CAUSE, HeadersToAdd.EX_MSG,
                HeadersToAdd.EX_STACKTRACE);
        var headers = new DeadLetterHeaders(json, clock, retries.maxRetries() + 1);
        recoverer.setHeadersFunction(headers::of);

        var backOff = new ExponentialBackOffWithMaxRetries(retries.maxRetries());
        backOff.setInitialInterval(retries.initialBackoff().toMillis());
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(retries.maxBackoff().toMillis());

        var errorHandler = new DefaultErrorHandler(recoverer, backOff);
        errorHandler.addNotRetryableExceptions(DeadLetterException.class);
        return errorHandler;
    }

    private static NewTopic topic(String name, OrderProcessorProperties.Topics topics) {
        return TopicBuilder.name(name).partitions(topics.partitions()).replicas(topics.replicas()).build();
    }
}
