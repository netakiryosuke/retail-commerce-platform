package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.OrderEventType;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.UUID;

public record InboundEvent(
        @NotNull
        UUID eventId,
        @NotNull
        UUID orderId,
        @Positive
        @Max(SalesNumbers.MAX)
        long orderSequence,
        @NotNull
        @Valid
        BusinessKey businessKey,
        @NotNull
        @Valid
        PayloadHash payloadHash,
        @NotNull
        OrderEventType eventType,
        @NotNull
        Instant processedAt) {

    public InboundEvent(UUID eventId, UUID orderId, long orderSequence, BusinessKey businessKey,
            PayloadHash payloadHash, OrderEventType eventType, Instant processedAt) {
        this.eventId = eventId;
        this.orderId = orderId;
        this.orderSequence = orderSequence;
        this.businessKey = businessKey;
        this.payloadHash = payloadHash;
        this.eventType = eventType;
        this.processedAt = processedAt;
        DomainValidator.validate(this);
    }

    // 再送側の処理時刻は初回の成功記録と一致する必要がない。
    public boolean matchesEvidence(InboundEvent other) {
        return other != null
                && eventId.equals(other.eventId)
                && orderId.equals(other.orderId)
                && orderSequence == other.orderSequence
                && businessKey.equals(other.businessKey)
                && payloadHash.equals(other.payloadHash)
                && eventType == other.eventType;
    }
}
