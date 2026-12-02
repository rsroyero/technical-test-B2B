package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.OrderProcessedEvent;
import com.b2b.orders.application.port.ProcessedOrderPublisher;
import com.b2b.orders.application.port.PublicationFailedException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.kafka.core.KafkaTemplate;

public final class KafkaProcessedOrderPublisher implements ProcessedOrderPublisher {

    private final KafkaTemplate<String, byte[]> kafka;
    private final OrderMessageJson json;
    private final String topic;
    private final Duration timeout;

    public KafkaProcessedOrderPublisher(KafkaTemplate<String, byte[]> kafka, OrderMessageJson json, String topic,
            Duration timeout) {
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
        this.timeout = timeout;
    }

    @Override
    public void publish(OrderProcessedEvent event) throws PublicationFailedException {
        try {
            kafka.send(topic, event.orderId(), json.writeOrderProcessed(event))
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PublicationFailedException("interrupted while publishing", e);
        } catch (ExecutionException | TimeoutException | org.apache.kafka.common.KafkaException
                | org.springframework.kafka.KafkaException e) {
            throw new PublicationFailedException("Kafka did not confirm the event", e);
        }
    }
}
