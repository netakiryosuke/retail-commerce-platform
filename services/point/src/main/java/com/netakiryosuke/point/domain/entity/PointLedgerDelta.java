package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointAmounts;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public record PointLedgerDelta(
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
        List<@NotNull @Valid PrincipalChange> principalChanges) {

    public PointLedgerDelta(PointTransactionKind kind, long balanceDelta, long reservedDelta,
            long availablePrincipalDelta, long realizedDebtDelta, long resultingBalance, long resultingReserved,
            Long epoch, Instant occurredAt, List<PrincipalChange> principalChanges) {
        this.kind = kind;
        this.balanceDelta = balanceDelta;
        this.reservedDelta = reservedDelta;
        this.availablePrincipalDelta = availablePrincipalDelta;
        this.realizedDebtDelta = realizedDebtDelta;
        this.resultingBalance = resultingBalance;
        this.resultingReserved = resultingReserved;
        this.epoch = epoch;
        this.occurredAt = occurredAt;
        this.principalChanges = principalChanges == null ? null
                : Collections.unmodifiableList(new ArrayList<>(principalChanges));
        DomainValidator.validate(this);
    }

    public record PrincipalChange(
            @NotNull
            UUID reservationId,
            @Min(-PointAmounts.MAX)
            @Max(PointAmounts.MAX)
            long principalDelta,
            @PositiveOrZero
            @Max(PointAmounts.MAX)
            long resultingPrincipal) {

        public PrincipalChange(UUID reservationId, long principalDelta, long resultingPrincipal) {
            this.reservationId = reservationId;
            this.principalDelta = principalDelta;
            this.resultingPrincipal = resultingPrincipal;
            DomainValidator.validate(this);
            if (principalDelta == 0 || resultingPrincipal - principalDelta < 0
                    || resultingPrincipal - principalDelta > PointAmounts.MAX) {
                throw new IllegalArgumentException("Invalid reservation principal change");
            }
        }
    }
}
