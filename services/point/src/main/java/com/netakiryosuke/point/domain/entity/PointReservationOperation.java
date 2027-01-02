package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.validation.CodePointLength;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.UUID;

public record PointReservationOperation(
        @NotNull @CodePointLength(max = 128) String operationKey,
        @NotNull UUID memberId,
        @NotNull PointOperationKind kind,
        @NotNull @Pattern(regexp = "[0-9a-f]{64}") String inputHash,
        @NotNull @CodePointLength(max = 128) String resultRef,
        @NotNull Instant completedAt,
        UUID targetReservationId,
        @Positive @Max(PointAmounts.MAX) Long accountVersionAfter
) {
    public PointReservationOperation(String operationKey, UUID memberId, PointOperationKind kind,
            String inputHash, String resultRef, Instant completedAt, UUID targetReservationId,
            Long accountVersionAfter) {
        this.operationKey = operationKey;
        this.memberId = memberId;
        this.kind = kind;
        this.inputHash = inputHash;
        this.resultRef = resultRef;
        this.completedAt = completedAt;
        this.targetReservationId = targetReservationId;
        this.accountVersionAfter = accountVersionAfter;
        DomainValidator.validate(this);
        if ((kind != PointOperationKind.RESERVE && kind != PointOperationKind.RELEASE)
                || (accountVersionAfter != null && targetReservationId == null)) {
            throw new IllegalArgumentException("Invalid stored reservation operation");
        }
    }

    @Override
    public String toString() {
        return "PointReservationOperation[redacted]";
    }
}
