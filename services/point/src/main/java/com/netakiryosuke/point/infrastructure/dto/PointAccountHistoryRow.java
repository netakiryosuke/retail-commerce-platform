package com.netakiryosuke.point.infrastructure.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record PointAccountHistoryRow(
        UUID memberId,
        long balance,
        long reserved,
        long availablePrincipal,
        long realizedDebt,
        String state,
        long version,
        Long currentEpoch,
        long operationCount,
        long periodCount,
        long reservationCount,
        long foreignChangeCount,
        UUID transactionId,
        String operationKey,
        Integer sequence,
        String transactionKind,
        Long balanceDelta,
        Long reservedDelta,
        Long availablePrincipalDelta,
        Long realizedDebtDelta,
        Long resultingBalance,
        Long resultingReserved,
        Long transactionEpoch,
        OffsetDateTime occurredAt,
        String operationKind,
        Long accountVersionBefore,
        Long accountVersionAfter,
        OffsetDateTime completedAt,
        Long periodEpoch,
        LocalDate lastEarnedOn,
        LocalDate validThrough,
        OffsetDateTime closedAt,
        UUID changedReservationId,
        Long principalDelta,
        Long resultingPrincipal,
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
        Long reservationVersion,
        OffsetDateTime operationOccurredAt,
        UUID targetReservationId,
        UUID operationOrderId,
        Long orderSequence,
        String releaseMode,
        UUID targetOrderId,
        String adjustmentKind,
        String resultRef,
        String actorRef,
        String reason) {

    @Override
    public String toString() {
        return "PointAccountHistoryRow[redacted]";
    }
}
