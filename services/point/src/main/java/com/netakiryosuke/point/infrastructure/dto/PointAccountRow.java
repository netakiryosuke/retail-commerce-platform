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
        Long firstEarnedPoints,
        String firstEarnOperationKind,
        Long firstEarnVersion,
        OffsetDateTime firstEarnCompletedAt,
        UUID reservationId,
        UUID reservationMemberId,
        String reservationKey,
        UUID checkoutId,
        UUID attemptId,
        UUID orderId,
        Long amount,
        Long protectedPrincipal,
        OffsetDateTime reservedAt,
        Long reservationEpoch,
        String reservationState,
        Long reservationVersion) {

    @Override
    public String toString() {
        return "PointAccountRow[redacted]";
    }
}
