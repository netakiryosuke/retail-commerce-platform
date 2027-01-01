package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.validation.CodePointLength;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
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
        @NotNull
        @CodePointLength(max = 200)
        String businessKey,
        @NotNull
        UUID orderId,
        @Positive
        @Max(PointAmounts.MAX)
        long orderSequence,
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
            UUID orderId, long orderSequence, String inputHash, String resultRef, String actorRef,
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
        validateAccountOnlyMovement();
    }

    private void validateAccountOnlyMovement() {
        PointTransactionKind expected = kind == PointOperationKind.ORDER_SHIPPED ? PointTransactionKind.EARN : PointTransactionKind.REVOKE;
        if (!mutation.before().reservations().isEmpty() || !mutation.account().reservations().isEmpty()
                || mutation.ledger().isEmpty() || mutation.ledger().size() != transactionIds.size()
                || new HashSet<>(transactionIds).size() != transactionIds.size()
                || transactionIds.stream().anyMatch(id -> id.version() != 7 || id.variant() != 2)
                || mutation.ledger().stream().noneMatch(delta -> delta.kind() == expected)
                || mutation.ledger().stream().anyMatch(delta -> (delta.kind() != expected && delta.kind() != PointTransactionKind.EXPIRE)
                    || !delta.principalChanges().isEmpty() || delta.reservedDelta() != 0 || delta.resultingReserved() != 0
                    || delta.occurredAt().isAfter(completedAt))) {
            throw new IllegalArgumentException("Unsupported account persistence movement");
        }
    }

    @Override
    public String toString() {
        return "PointMutationRecord[redacted]";
    }
}
