package com.netakiryosuke.core.infrastructure.dto;

import com.netakiryosuke.core.domain.entity.InboundEvent;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.OrderEventType;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import java.time.OffsetDateTime;
import java.util.UUID;

public record InboundEventRow(UUID eventId, UUID orderId, long orderSequence, String businessKey,
        byte[] payloadHash, String eventType, OffsetDateTime processedAt) {

    public InboundEvent toDomain() {
        OrderEventType type = switch (eventType) {
            case "OrderAccepted" -> OrderEventType.ORDER_ACCEPTED;
            case "OrderCancelled" -> OrderEventType.ORDER_CANCELLED;
            case "OrderShipped" -> OrderEventType.ORDER_SHIPPED;
            case "ReturnRefunded" -> OrderEventType.RETURN_REFUNDED;
            default -> throw new IllegalStateException("Invalid persisted event type");
        };
        return new InboundEvent(eventId, orderId, orderSequence, new BusinessKey(businessKey),
                new PayloadHash(payloadHash), type, processedAt.toInstant());
    }

    @Override
    public String toString() {
        return "InboundEventRow[redacted]";
    }
}
