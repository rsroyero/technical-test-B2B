package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.ProcessOrderUseCase;
import com.b2b.orders.application.ProcessingOutcome;
import com.b2b.orders.domain.validation.OrderSubmission;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;

public class OrderCreatedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderCreatedListener.class);

    private final ProcessOrderUseCase useCase;
    private final OrderMessageJson json;

    public OrderCreatedListener(ProcessOrderUseCase useCase, OrderMessageJson json) {
        this.useCase = useCase;
        this.json = json;
    }

    @KafkaListener(topics = "${orders.topics.input}")
    public void onOrderCreated(ConsumerRecord<String, byte[]> record) {
        long start = System.nanoTime();
        try {
            OrderSubmission submission = json.readOrderCreated(record.value());
            putLogContext("orderId", submission.orderId());
            putLogContext("eventId", submission.eventId());
            log.info("Order received (partition {}, offset {})", record.partition(), record.offset());

            ProcessingOutcome outcome = useCase.process(submission);
            switch (outcome) {
                case ProcessingOutcome.Processed processed -> log.info("Order processed: {} in {} ms", processed.status(), elapsedMillis(start));
                case ProcessingOutcome.Duplicate duplicate -> log.info("Duplicate event ignored");
                case ProcessingOutcome.Stale stale ->
                        log.info("Stale revision ignored; revision {} is already stored", stale.currentVersion());
                case ProcessingOutcome.DeadLetter deadLetter -> {
                    log.warn("Order sent to the DLT: {} - {}", deadLetter.category(), deadLetter.cause());
                    throw new DeadLetterException(deadLetter.category(), deadLetter.cause(), deadLetter.attempts());
                }
            }
        } finally {
            MDC.remove("orderId");
            MDC.remove("eventId");
        }
    }

    private static long elapsedMillis(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static void putLogContext(String key, String value) {
        if (value != null) {
            MDC.put(key, value);
        }
    }
}
