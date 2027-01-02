package com.netakiryosuke.core.infrastructure.dto;

import com.netakiryosuke.core.domain.entity.OrderEventProgress;
import com.netakiryosuke.core.domain.valueobject.OrderEventProgressState;
import java.time.OffsetDateTime;
import java.util.UUID;

public record OrderEventProgressRow(UUID orderId, long lastSequence, String state, OffsetDateTime updatedAt) {
    public OrderEventProgress toDomain() {
        return new OrderEventProgress(orderId, lastSequence, OrderEventProgressState.valueOf(state), updatedAt.toInstant());
    }
}
