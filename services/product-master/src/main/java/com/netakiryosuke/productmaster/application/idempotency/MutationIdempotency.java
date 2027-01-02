package com.netakiryosuke.productmaster.application.idempotency;

import com.netakiryosuke.productmaster.application.port.MutationRecordStore;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.IdempotencyRecord;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MutationScope;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.Operation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY, isolation = Isolation.READ_COMMITTED)
public class MutationIdempotency {
    private static final int RETENTION_DAYS = 90;

    private final MutationRecordStore mutationRecordStore;

    public MutationIdempotency(MutationRecordStore mutationRecordStore) {
        this.mutationRecordStore = mutationRecordStore;
    }

    /**
     * 認可・入力検証済みの個別操作に対する処理権を取得する。
     * 呼出元の業務TX内で業務更新、監査、成功確定を行い、失敗時は全体をロールバックする。
     */
    public Claim claim(MutationScope scope, UUID newResultId, RequestDigest requestDigest, Clock clock) {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(newResultId);
        Objects.requireNonNull(requestDigest);
        Objects.requireNonNull(clock);
        if (scope.operation() == Operation.RECEIVE_PRODUCT_IMPORT || scope.operation() == Operation.IMPORT_PRODUCTS) {
            throw new IllegalArgumentException("CSV mutation is not supported");
        }

        Optional<IdempotencyRecord> existing = mutationRecordStore.lookupForUpdate(scope);
        if (existing.isPresent()) {
            return resolveReplay(scope, existing.orElseThrow(), requestDigest, clock);
        }

        String digestKeyVersion = requestDigest.currentKeyVersion();
        IdempotencyRecord record = new IdempotencyRecord(scope, resolveDigest(requestDigest, digestKeyVersion),
                digestKeyVersion, newResultId, expiry(clock));
        if (mutationRecordStore.tryInsert(record)) {
            return new Claim(scope, newResultId, false);
        }

        IdempotencyRecord committed = mutationRecordStore.lookupForUpdate(scope)
                .orElseThrow(MutationConflictException::new);
        return resolveReplay(scope, committed, requestDigest, clock);
    }

    /**
     * 新規処理権を取得し業務更新と監査追記に成功した呼出元が、同じTX内で期限を確定する。
     * 再送では業務更新・監査追記・期限延長を行わない。
     */
    public void finalizeSuccess(Claim claim, Clock clock) {
        Objects.requireNonNull(claim);
        Objects.requireNonNull(clock);
        if (claim.isReplay()) {
            throw new IllegalStateException("Replay cannot be finalized");
        }
        mutationRecordStore.finalizeExpiry(claim.scope, expiry(clock));
    }

    private Claim resolveReplay(MutationScope scope, IdempotencyRecord record, RequestDigest requestDigest, Clock clock) {
        if (!scope.equals(record.scope())) {
            throw new IllegalStateException("Stored mutation scope is inconsistent");
        }
        if (!clock.instant().isBefore(record.expiresAt())) {
            throw new MutationConflictException();
        }
        String expectedDigest = resolveDigest(requestDigest, record.digestKeyVersion());
        if (!MessageDigest.isEqual(expectedDigest.getBytes(StandardCharsets.US_ASCII),
                record.requestDigest().getBytes(StandardCharsets.US_ASCII))) {
            throw new MutationConflictException();
        }
        return new Claim(scope, record.resultId(), true);
    }

    private String resolveDigest(RequestDigest requestDigest, String digestKeyVersion) {
        if (digestKeyVersion == null || !digestKeyVersion.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalStateException("Mutation digest key version is unavailable");
        }
        String digest = requestDigest.digestFor(digestKeyVersion);
        if (digest == null || !digest.matches("[0-9a-f]{64}")) {
            throw new IllegalStateException("Mutation digest is unavailable");
        }
        return digest;
    }

    private Instant expiry(Clock clock) {
        return clock.instant().truncatedTo(ChronoUnit.MICROS).plus(RETENTION_DAYS, ChronoUnit.DAYS);
    }

    /**
     * 呼出元の検証済み要求に対するHMAC計算。鍵が取得できない版では例外を送出し、
     * 別の鍵版やハッシュへ代替しない。入力の具体的な型付き正規化は各UCの責務とする。
     */
    public interface RequestDigest {
        String currentKeyVersion();

        String digestFor(String keyVersion);
    }

    public static final class Claim {
        private final MutationScope scope;
        private final UUID resultId;
        private final boolean replay;

        private Claim(MutationScope scope, UUID resultId, boolean replay) {
            this.scope = scope;
            this.resultId = resultId;
            this.replay = replay;
        }

        public UUID resultId() {
            return resultId;
        }

        public boolean isReplay() {
            return replay;
        }

        @Override
        public String toString() {
            return "Claim[redacted]";
        }
    }
}
