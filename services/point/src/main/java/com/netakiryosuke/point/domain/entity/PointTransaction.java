package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.validation.CodePointLength;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;

public record PointTransaction(
        @NotNull
        UUID id,
        @NotNull
        UUID memberId,
        @NotNull
        PointTransactionKind kind,
        @Min(-PointAmounts.MAX)
        @Max(PointAmounts.MAX)
        long balanceDelta,
        @Min(-PointAmounts.MAX)
        @Max(PointAmounts.MAX)
        long reservedDelta,
        @Min(-PointAmounts.MAX)
        @Max(PointAmounts.MAX)
        long availablePrincipalDelta,
        @Min(-PointAmounts.MAX)
        @Max(PointAmounts.MAX)
        long realizedDebtDelta,
        @Min(-PointAmounts.MAX)
        @Max(PointAmounts.MAX)
        long resultingBalance,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long resultingReserved,
        @Positive
        @Max(PointAmounts.MAX)
        Long epoch,
        @NotNull
        Instant occurredAt,
        @NotNull
        UUID operationRef,
        @Positive
        int sequence,
        @NotNull
        @CodePointLength(max = 128)
        String actorRef,
        @NotNull
        @CodePointLength(max = 64)
        String reasonCode) {

    public PointTransaction(UUID id, UUID memberId, PointTransactionKind kind, long balanceDelta,
            long reservedDelta, long availablePrincipalDelta, long realizedDebtDelta, long resultingBalance,
            long resultingReserved, Long epoch, Instant occurredAt, UUID operationRef, int sequence,
            String actorRef, String reasonCode) {
        this.id = id;
        this.memberId = memberId;
        this.kind = kind;
        this.balanceDelta = balanceDelta;
        this.reservedDelta = reservedDelta;
        this.availablePrincipalDelta = availablePrincipalDelta;
        this.realizedDebtDelta = realizedDebtDelta;
        this.resultingBalance = resultingBalance;
        this.resultingReserved = resultingReserved;
        this.epoch = epoch;
        this.occurredAt = occurredAt;
        this.operationRef = operationRef;
        this.sequence = sequence;
        this.actorRef = actorRef;
        this.reasonCode = reasonCode;
        DomainValidator.validate(this);
        if ((sequence == 1) != id.equals(operationRef)) {
            throw new IllegalArgumentException("Invalid point transaction operation reference");
        }
    }

    @Override
    public String toString() {
        return "PointTransaction[redacted]";
    }
}
