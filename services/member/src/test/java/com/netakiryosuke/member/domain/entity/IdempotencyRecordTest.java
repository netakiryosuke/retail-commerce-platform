package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IdempotencyRecordTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final IdempotencyRecordKey key = new IdempotencyRecordKey("a".repeat(64),
            IdempotencyRecordKey.Operation.REGISTER, "b".repeat(64));
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("成功結果は会員IDと会員版を保持し確定時刻から7日で失効する")
    void succeedsWithFixedExpiry() {
        // Given
        Instant expires = NOW.plus(7, ChronoUnit.DAYS);

        // When
        IdempotencyRecord record = IdempotencyRecord.succeeded(key, "c".repeat(64), "v1", memberId, 0, NOW);

        // Then
        Assertions.assertThat(record.memberId()).isEqualTo(memberId);
        Assertions.assertThat(record.resultRef()).isEqualTo(memberId);
        Assertions.assertThat(record.resultVersion()).isZero();
        Assertions.assertThat(record.status()).isEqualTo(IdempotencyRecord.Status.SUCCEEDED);
        Assertions.assertThat(record.expiresAt()).isEqualTo(expires);
        Assertions.assertThat(record.isExpiredAt(expires.minusNanos(1))).isFalse();
        Assertions.assertThat(record.isExpiredAt(expires)).isTrue();
        Assertions.assertThat(record.isExpiredAt(expires.plusSeconds(1))).isTrue();
    }

    @Test
    @DisplayName("複合識別子とダイジェストは小文字16進64桁に限定する")
    void rejectsMalformedHashes() {
        // Given
        String uppercase = "A".repeat(64);
        String shortHash = "a".repeat(63);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new IdempotencyRecordKey(uppercase, IdempotencyRecordKey.Operation.REGISTER, "b".repeat(64)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new IdempotencyRecordKey("a".repeat(64), null, "b".repeat(64)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new IdempotencyRecordKey("a".repeat(64), IdempotencyRecordKey.Operation.REGISTER, shortHash));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                IdempotencyRecord.succeeded(key, uppercase, "v1", memberId, 0, NOW));
    }

    @Test
    @DisplayName("復元時も結果参照・状態・版・時刻精度・鍵版の制約を維持する")
    void rejectsInconsistentStoredValues() {
        // Given
        Instant expires = NOW.plus(7, ChronoUnit.DAYS);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new IdempotencyRecord(key, "c".repeat(64), "v1", memberId, UUID.randomUUID(), 0,
                        IdempotencyRecord.Status.SUCCEEDED, expires));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new IdempotencyRecord(key, "c".repeat(64), "v1", memberId, memberId, -1,
                        IdempotencyRecord.Status.SUCCEEDED, expires));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new IdempotencyRecord(key, "c".repeat(64), "v1", memberId, memberId, 0, null, expires));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                IdempotencyRecord.succeeded(key, "c".repeat(64), "v1", memberId, 0, NOW.plusNanos(1)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                IdempotencyRecord.succeeded(key, "c".repeat(64), "", memberId, 0, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                IdempotencyRecord.succeeded(key, "c".repeat(64), "𠮷".repeat(33), memberId, 0, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                IdempotencyRecord.succeeded(key, "c".repeat(64), String.valueOf((char) 0), memberId, 0, NOW));
        Assertions.assertThat(IdempotencyRecord.succeeded(key, "c".repeat(64), "𠮷".repeat(32),
                memberId, 0, NOW).hashKeyVersion()).isEqualTo("𠮷".repeat(32));
    }

    @Test
    @DisplayName("文字列表現から主体照合値・キー・入力ダイジェスト・会員IDを漏らさない")
    void redactsSensitiveReferences() {
        // Given
        IdempotencyRecord record = IdempotencyRecord.succeeded(key, "c".repeat(64), "private-fixture-version",
                memberId, 1, NOW);

        // When
        String rendered = record.toString();

        // Then
        Assertions.assertThat(key.toString()).doesNotContain(key.actorScopeHash(), key.keyHash());
        Assertions.assertThat(rendered).doesNotContain(key.actorScopeHash(), key.keyHash(), record.requestDigest(),
                record.hashKeyVersion(), memberId.toString());
    }
}
