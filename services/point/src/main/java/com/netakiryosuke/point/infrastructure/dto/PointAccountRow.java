package com.netakiryosuke.point.infrastructure.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record PointAccountRow(
        UUID memberId,
        long balance,
        long reserved,
        long availablePrincipal,
        long realizedDebt,
        String state,
        long version,
        Long currentEpoch,
        boolean unsupportedMovement,
        Long periodEpoch,
        LocalDate lastEarnedOn,
        LocalDate validThrough,
        OffsetDateTime closedAt,
        OffsetDateTime openedAt,
        OffsetDateTime firstEarnedAt,
        long firstEarnedPoints,
        String firstEarnOperationKind,
        Long firstEarnVersion,
        OffsetDateTime firstEarnCompletedAt,
        UUID reservationId,
        UUID reservationMemberId,
        String reservationKey,
        UUID checkoutId,
        UUID attemptId,
        UUID orderId,
        long amount,
        long protectedPrincipal,
        OffsetDateTime reservedAt,
        long reservationEpoch,
        String reservationState,
        long reservationVersion) {

    @Override
    public String toString() {
        return "PointAccountRow[redacted]";
    }
}
