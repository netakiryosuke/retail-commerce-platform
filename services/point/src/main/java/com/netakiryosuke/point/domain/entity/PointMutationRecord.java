package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.validation.CodePointLength;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import com.netakiryosuke.point.domain.valueobject.PointReleaseMode;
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
import java.util.Objects;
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
        List<@NotNull UUID> transactionIds,
        @NotNull
        Instant operationOccurredAt,
        UUID targetReservationId,
        PointReleaseMode releaseMode,
        UUID targetOrderId
) {
    public PointMutationRecord(PointMutation mutation, String operationKey, PointOperationKind kind, String businessKey,
            UUID orderId, Long orderSequence, String inputHash, String resultRef, String actorRef,
            String reason, Instant completedAt, List<UUID> transactionIds) {
        this(mutation, operationKey, kind, businessKey, orderId, orderSequence, inputHash, resultRef, actorRef,
                reason, completedAt, transactionIds,
                mutation == null || mutation.ledger().isEmpty() ? null : mutation.ledger().getLast().occurredAt(),
                kind == PointOperationKind.RESERVE && mutation != null && !mutation.ledger().isEmpty()
                        && !mutation.ledger().getLast().principalChanges().isEmpty()
                        ? mutation.ledger().getLast().principalChanges().getFirst().reservationId() : null, null, null);
    }

    public PointMutationRecord(PointMutation mutation, String operationKey, PointOperationKind kind, String businessKey,
            UUID orderId, Long orderSequence, String inputHash, String resultRef, String actorRef,
            String reason, Instant completedAt, List<UUID> transactionIds, Instant operationOccurredAt, UUID targetReservationId) {
        this(mutation, operationKey, kind, businessKey, orderId, orderSequence, inputHash, resultRef, actorRef, reason,
                completedAt, transactionIds, operationOccurredAt, targetReservationId, null, null);
    }

    public PointMutationRecord(PointMutation mutation, String operationKey, PointOperationKind kind, String businessKey,
            UUID orderId, Long orderSequence, String inputHash, String resultRef, String actorRef,
            String reason, Instant completedAt, List<UUID> transactionIds, Instant operationOccurredAt,
            UUID targetReservationId, PointReleaseMode releaseMode, UUID targetOrderId) {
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
        this.operationOccurredAt = operationOccurredAt;
        this.targetReservationId = targetReservationId;
        this.releaseMode = releaseMode;
        this.targetOrderId = targetOrderId;
        DomainValidator.validate(this);
        validateMovement();
    }

    private void validateMovement() {
        boolean reservationOperation = kind == PointOperationKind.RESERVE || kind == PointOperationKind.RELEASE;
        boolean synchronousOperation = reservationOperation || kind == PointOperationKind.ADJUST;
        if ((synchronousOperation && (orderId != null || orderSequence != null))
                || (!synchronousOperation && (businessKey == null || orderId == null || orderSequence == null))
                || (kind == PointOperationKind.ADJUST) != (mutation.adjustmentKind() != null)
                || mutation.before().reservations().stream().anyMatch(reservation -> reservation.state() == PointReservationState.CONSUMED)
                || mutation.account().reservations().stream().anyMatch(reservation -> reservation.state() == PointReservationState.CONSUMED)
                || (kind != PointOperationKind.RELEASE && (releaseMode != null || targetOrderId != null))
                || mutation.ledger().size() != transactionIds.size()
                || new HashSet<>(transactionIds).size() != transactionIds.size()
                || transactionIds.stream().anyMatch(id -> id.version() != 7 || id.variant() != 2)
                || operationOccurredAt.isAfter(completedAt)
                || mutation.ledger().stream().anyMatch(delta -> !delta.occurredAt().equals(operationOccurredAt))) {
            throw new IllegalArgumentException("Unsupported account persistence movement");
        }
        if (kind == PointOperationKind.RELEASE || kind == PointOperationKind.ORDER_CANCELLED) {
            verifyRelease();
            return;
        }
        if (kind == PointOperationKind.ORDER_ACCEPTED) {
            verifyBinding();
            return;
        }
        PointTransactionKind expected = switch (kind) {
            case ORDER_SHIPPED -> PointTransactionKind.EARN;
            case RETURN_REFUNDED -> PointTransactionKind.REVOKE;
            case RESERVE -> PointTransactionKind.RESERVE;
            case ADJUST -> PointTransactionKind.ADJUST;
            case ORDER_ACCEPTED, RELEASE, ORDER_CANCELLED -> throw new IllegalStateException("Movement already verified");
        };
        if (mutation.ledger().isEmpty() || mutation.ledger().getLast().kind() != expected
                || mutation.ledger().stream().anyMatch(delta -> delta.kind() != expected && delta.kind() != PointTransactionKind.EXPIRE)
                || (reservationOperation && !Objects.equals(targetReservationId,
                    mutation.ledger().getLast().principalChanges().getFirst().reservationId()))
                || (!reservationOperation && targetReservationId != null)) {
            throw new IllegalArgumentException("Unsupported account persistence movement");
        }
        if (kind == PointOperationKind.ADJUST
                && (!Objects.equals(resultRef, transactionIds.getLast().toString())
                    || !mutation.before().adjust(mutation.ledger().getLast().balanceDelta(), mutation.adjustmentKind(),
                        operationOccurredAt).equals(mutation))) {
            throw new IllegalArgumentException("Unsupported adjustment persistence movement");
        }
    }

    private void verifyRelease() {
        if (targetReservationId == null) {
            throw new IllegalArgumentException("Release target not found");
        }
        PointMutation expected;
        if (kind == PointOperationKind.ORDER_CANCELLED) {
            expected = mutation.before().releaseOrder(targetReservationId, orderId, operationOccurredAt);
        } else if (releaseMode == PointReleaseMode.CHECKOUT_COMPENSATION && targetOrderId == null) {
            expected = mutation.before().releaseCompensation(targetReservationId, operationOccurredAt);
        } else if (releaseMode == PointReleaseMode.ORDER_CANCELLED && targetOrderId != null) {
            expected = mutation.before().releaseOrder(targetReservationId, targetOrderId, operationOccurredAt);
        } else {
            throw new IllegalArgumentException("Unsupported release mode");
        }
        if (!expected.equals(mutation)) {
            throw new IllegalArgumentException("Unsupported account persistence movement");
        }
    }

    private void verifyBinding() {
        PointReservation target = mutation.before().reservations().stream()
                .filter(reservation -> reservation.id().equals(targetReservationId))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Binding target not found"));
        if (target.orderId() != null || orderSequence != 1L
                || !mutation.before().bindOrder(target.id(), orderId, target.memberId(), target.checkoutId(),
                        target.amount(), operationOccurredAt).equals(mutation)) {
            throw new IllegalArgumentException("Unsupported account persistence movement");
        }
    }

    @Override
    public String toString() {
        return "PointMutationRecord[redacted]";
    }
}
