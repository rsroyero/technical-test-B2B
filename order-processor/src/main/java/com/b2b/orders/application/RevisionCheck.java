package com.b2b.orders.application;

import com.b2b.orders.application.port.StoredOrder;
import com.b2b.orders.domain.model.Order;

enum RevisionCheck {
    NEWER,
    RETRY_AFTER_TECHNICAL_FAILURE,
    DUPLICATE,
    STALE,
    CONFLICT;

    static RevisionCheck of(Order incoming, StoredOrder stored) {
        if (stored.eventId().equals(incoming.eventId())) {
            return stored.status() == OrderStatus.TECHNICAL_FAILURE ? RETRY_AFTER_TECHNICAL_FAILURE : DUPLICATE;
        }
        if (stored.eventVersion() > incoming.eventVersion()) {
            return STALE;
        }
        if (stored.eventVersion() == incoming.eventVersion()) {
            return CONFLICT;
        }
        return NEWER;
    }

    boolean needsProcessing() {
        return this == NEWER || this == RETRY_AFTER_TECHNICAL_FAILURE;
    }
}
