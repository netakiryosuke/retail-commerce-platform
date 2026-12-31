package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.OrderEventProgressState;
import com.netakiryosuke.core.domain.valueobject.OrderEventType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;

public record OrderEventProgress(
        @NotNull
        UUID orderId,
        @PositiveOrZero
        @Max(SalesNumbers.MAX)
        long lastSequence,
        @NotNull
        OrderEventProgressState state,
        @NotNull
        Instant updatedAt) {

    public OrderEventProgress(UUID orderId, long lastSequence, OrderEventProgressState state, Instant updatedAt) {
        this.orderId = orderId;
        this.lastSequence = lastSequence;
        this.state = state;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
        boolean validSequence = switch (state) {
            case INITIAL -> lastSequence == 0;
            case ACCEPTED -> lastSequence == 1;
            case CANCELLED -> lastSequence == 2;
            case SHIPPED -> lastSequence >= 2;
        };
        if (!validSequence) {
            throw new IllegalArgumentException("Invalid order event progress");
        }
    }

    public static OrderEventProgress start(UUID orderId, Instant updatedAt) {
        return new OrderEventProgress(orderId, 0, OrderEventProgressState.INITIAL, updatedAt);
    }

    // 既処理sequenceの同一性は受信記録との照合が必要なため、進捗だけで再送を成功扱いしない。
    public OrderEventProgress advance(InboundEvent inboundEvent) {
        if (inboundEvent == null || !orderId.equals(inboundEvent.orderId())) {
            throw new IllegalArgumentException("Order event does not belong to progress");
        }
        if (inboundEvent.orderSequence() != SalesNumbers.add(lastSequence, 1)) {
            throw new IllegalStateException("Order event sequence is not next");
        }
        OrderEventType eventType = inboundEvent.eventType();
        OrderEventProgressState nextState = switch (eventType) {
            case ORDER_ACCEPTED -> OrderEventProgressState.ACCEPTED;
            case ORDER_CANCELLED -> OrderEventProgressState.CANCELLED;
            case ORDER_SHIPPED, RETURN_REFUNDED -> OrderEventProgressState.SHIPPED;
        };
        boolean validTransition = switch (state) {
            case INITIAL -> eventType == OrderEventType.ORDER_ACCEPTED;
            case ACCEPTED -> eventType == OrderEventType.ORDER_CANCELLED || eventType == OrderEventType.ORDER_SHIPPED;
            case CANCELLED -> false;
            case SHIPPED -> eventType == OrderEventType.RETURN_REFUNDED;
        };
        if (!validTransition) {
            throw new IllegalStateException("Invalid order event transition");
        }
        return new OrderEventProgress(orderId, inboundEvent.orderSequence(), nextState, inboundEvent.processedAt());
    }
}
