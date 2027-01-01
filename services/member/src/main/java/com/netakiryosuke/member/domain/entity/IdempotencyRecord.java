package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.validation.CodePointLength;
import com.netakiryosuke.member.domain.validation.DomainValidator;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

public record IdempotencyRecord(
    @NotNull
    @Valid
    IdempotencyRecordKey key,
    @NotNull
    @Pattern(regexp = "[0-9a-f]{64}")
    String requestDigest,
    @NotEmpty
    @CodePointLength(max = 32)
    String hashKeyVersion,
    @NotNull
    UUID memberId,
    @NotNull
    UUID resultRef,
    @PositiveOrZero
    long resultVersion,
    @NotNull
    Status status,
    @NotNull
    Instant expiresAt
) {
    public enum Status {
        SUCCEEDED
    }

    public IdempotencyRecord(IdempotencyRecordKey key, String requestDigest, String hashKeyVersion,
            UUID memberId, UUID resultRef, long resultVersion, Status status, Instant expiresAt) {
        this.key = key;
        this.requestDigest = requestDigest;
        this.hashKeyVersion = hashKeyVersion;
        this.memberId = memberId;
        this.resultRef = resultRef;
        this.resultVersion = resultVersion;
        this.status = status;
        this.expiresAt = expiresAt;
        DomainValidator.validate(this);
        if (!memberId.equals(resultRef) || expiresAt.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("冪等結果の保存値が不正です");
        }
    }

    public static IdempotencyRecord succeeded(IdempotencyRecordKey key, String requestDigest,
            String hashKeyVersion, UUID memberId, long resultVersion, Instant succeededAt) {
        if (succeededAt == null) {
            throw new IllegalArgumentException("冪等結果の確定時刻が必要です");
        }
        return new IdempotencyRecord(key, requestDigest, hashKeyVersion, memberId, memberId, resultVersion,
                Status.SUCCEEDED, succeededAt.plus(7, ChronoUnit.DAYS));
    }

    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    @Override
    public String toString() {
        return "IdempotencyRecord[redacted]";
    }
}
