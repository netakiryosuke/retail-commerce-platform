package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.validation.CodePointLength;
import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;

public record WithdrawalRequest(
    @NotNull
    UUID id,
    @NotNull
    UUID memberId,
    @NotNull
    Status status,
    @NotNull
    RequesterType requesterType,
    @NotBlank
    @CodePointLength(max = 255)
    String actorRef,
    @CodePointLength(max = 100)
    String caseRef,
    @CodePointLength(max = 64)
    String reasonCode,
    @PositiveOrZero
    long version,
    @PositiveOrZero
    long expectedMemberVersion,
    @NotNull
    Instant createdAt,
    Instant decidedAt
) {
    public enum Status {
        PREPARING, ABORTING, REJECTED, COMMITTED
    }

    public enum RequesterType {
        SELF, DELEGATED
    }

    public WithdrawalRequest(UUID id, UUID memberId, Status status, RequesterType requesterType,
            String actorRef, String caseRef, String reasonCode, long version, long expectedMemberVersion,
            Instant createdAt, Instant decidedAt) {
        this.id = id;
        this.memberId = memberId;
        this.status = status;
        this.requesterType = requesterType;
        this.actorRef = actorRef;
        this.caseRef = caseRef;
        this.reasonCode = reasonCode;
        this.version = version;
        this.expectedMemberVersion = expectedMemberVersion;
        this.createdAt = createdAt;
        this.decidedAt = decidedAt;
        DomainValidator.validate(this);
        if (requesterType == RequesterType.DELEGATED && (caseRef == null || reasonCode == null)
                || caseRef != null && caseRef.isBlank() || reasonCode != null && reasonCode.isBlank()) {
            throw new IllegalArgumentException("退会依頼の案件参照または理由区分が不正です");
        }
        if (isPending() != (decidedAt == null)
                || decidedAt != null && decidedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("退会依頼の確定時刻が不正です");
        }
        if (createdAt.getNano() % 1000 != 0 || decidedAt != null && decidedAt.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("退会依頼の時刻精度が不正です");
        }
    }

    public static WithdrawalRequest prepare(UUID id, UUID memberId, RequesterType requesterType,
            String actorRef, String caseRef, String reasonCode, long expectedMemberVersion, Instant createdAt) {
        return new WithdrawalRequest(id, memberId, Status.PREPARING, requesterType, actorRef, caseRef,
                reasonCode, 0, expectedMemberVersion, createdAt, null);
    }

    public boolean isPending() {
        return status == Status.PREPARING || status == Status.ABORTING;
    }

    public WithdrawalRequest beginAbort() {
        requirePreparing();
        return transition(Status.ABORTING, null);
    }

    /**
     * 同じ依頼のEC・ポイント準備成功と会員版をApplicationServiceが再確認し、
     * 会員原簿の退会成立と同一トランザクション内でのみ実行する。
     */
    public WithdrawalRequest commit(long currentMemberVersion, Instant decidedAt) {
        requirePreparing();
        if (currentMemberVersion != expectedMemberVersion) {
            throw new IllegalStateException("退会依頼の対象会員版が一致しません");
        }
        return transition(Status.COMMITTED, decidedAt);
    }

    /**
     * 必要な全abortの確認、または準備の拒否により保持が存在しないことの確認後にのみ実行する。
     */
    public WithdrawalRequest reject(Instant decidedAt) {
        if (!isPending()) {
            throw new IllegalStateException("確定した退会依頼の結果は変更できません");
        }
        return transition(Status.REJECTED, decidedAt);
    }

    private void requirePreparing() {
        if (status != Status.PREPARING) {
            throw new IllegalStateException("現在の退会依頼状態では実行できません");
        }
    }

    private WithdrawalRequest transition(Status nextStatus, Instant nextDecidedAt) {
        return new WithdrawalRequest(id, memberId, nextStatus, requesterType, actorRef, caseRef, reasonCode,
                Math.incrementExact(version), expectedMemberVersion, createdAt, nextDecidedAt);
    }

    @Override
    public String toString() {
        return "WithdrawalRequest[redacted]";
    }
}
