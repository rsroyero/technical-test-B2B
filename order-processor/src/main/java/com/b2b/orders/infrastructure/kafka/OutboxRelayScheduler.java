package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.OutboxRelay;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxRelay relay;

    public OutboxRelayScheduler(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${orders.outbox.relay-interval}",
            initialDelayString = "${orders.outbox.relay-interval}")
    public void publishPending() {
        try {
            int published = relay.publishPending();
            if (published > 0) {
                log.info("Outbox relay published {} pending event(s)", published);
            }
        } catch (RuntimeException e) {
            log.warn("Outbox relay run failed ({}); it will try again on the next run", e.getClass().getSimpleName());
        }
    }
}
