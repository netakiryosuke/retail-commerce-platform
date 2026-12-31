package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.UUID;

record ClaimedOutboxEvent(
        UUID eventId,
        UUID orderId,
        UUID leaseId,
        int attemptCount,
        String payload
) {
}
