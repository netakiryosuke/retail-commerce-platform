package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.validation.CodePointLength;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

public record PointMutationRecord(
        @NotNull
        @Valid
        PointMutation mutation,
        @NotNull
        @CodePointLength(max = 128)
        String operationKey,
        @NotNull
        PointOperationKind kind,
        @CodePointLength(max = 200)
        String businessKey,
        UUID orderId,
        @Positive
        @Max(PointAmounts.MAX)
        Long orderSequence,
        @NotNull
        @Pattern(regexp = "[0-9a-f]{64}")
        String inputHash,
        @NotNull
        @CodePointLength(max = 128)
        String resultRef,
        @NotNull
        @CodePointLength(max = 128)
        String actorRef,
        @NotNull
        @CodePointLength(max = 64)
        String reason,
        @NotNull
        Instant completedAt,
        @NotNull
        List<@NotNull UUID> transactionIds
) {
    public PointMutationRecord(PointMutation mutation, String operationKey, PointOperationKind kind, String businessKey,
            UUID orderId, Long orderSequence, String inputHash, String resultRef, String actorRef,
            String reason, Instant completedAt, List<UUID> transactionIds) {
        this.mutation = mutation;
        this.operationKey = operationKey;
        this.kind = kind;
        this.businessKey = businessKey;
        this.orderId = orderId;
        this.orderSequence = orderSequence;
        this.inputHash = inputHash;
        this.resultRef = resultRef;
        this.actorRef = actorRef;
        this.reason = reason;
        this.completedAt = completedAt;
        this.transactionIds = transactionIds == null ? null : Collections.unmodifiableList(new ArrayList<>(transactionIds));
        DomainValidator.validate(this);
        validateMovement();
    }

    private void validateMovement() {
        PointTransactionKind expected = switch (kind) {
            case ORDER_SHIPPED -> PointTransactionKind.EARN;
            case RETURN_REFUNDED -> PointTransactionKind.REVOKE;
            case RESERVE -> PointTransactionKind.RESERVE;
        };
        boolean reservationOperation = kind == PointOperationKind.RESERVE;
        if ((reservationOperation && (orderId != null || orderSequence != null))
                || (!reservationOperation && (businessKey == null || orderId == null || orderSequence == null))
                || mutation.before().reservations().stream().anyMatch(reservation ->
                    reservation.state() != PointReservationState.HELD || reservation.orderId() != null)
                || mutation.account().reservations().stream().anyMatch(reservation ->
                    reservation.state() != PointReservationState.HELD || reservation.orderId() != null)
                || mutation.ledger().isEmpty() || mutation.ledger().size() != transactionIds.size()
                || new HashSet<>(transactionIds).size() != transactionIds.size()
                || transactionIds.stream().anyMatch(id -> id.version() != 7 || id.variant() != 2)
                || mutation.ledger().getLast().kind() != expected
                || mutation.ledger().stream().anyMatch(delta -> (delta.kind() != expected && delta.kind() != PointTransactionKind.EXPIRE)
                    || delta.occurredAt().isAfter(completedAt))) {
            throw new IllegalArgumentException("Unsupported account persistence movement");
        }
    }

    @Override
    public String toString() {
        return "PointMutationRecord[redacted]";
    }
}
