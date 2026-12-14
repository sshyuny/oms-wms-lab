package com.sshyuny.omswms.shipment;

import java.time.LocalDateTime;

import com.sshyuny.omswms.common.OutboxEvent;

final class ShipmentEventFixture {

    private ShipmentEventFixture() {}

    static OutboxEvent createShipmentEvent(long orderId) {
        return new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": %d}
        """.formatted(orderId));
    }

    static OutboxEvent createRetryEvent(long orderId, int attemptCount, LocalDateTime lastFailedAt) {
        OutboxEvent event = createShipmentEvent(orderId);
        event.setAttemptCount(attemptCount);
        event.setLastFailedAt(lastFailedAt);
        return event;
    }
}
