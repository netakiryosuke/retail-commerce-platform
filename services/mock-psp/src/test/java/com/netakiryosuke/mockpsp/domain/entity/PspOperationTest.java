package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PspOperationTest {
    @Test
    @DisplayName("同じ商店・操作・キー・入力ダイジェストは同じ結果参照に再送する")
    void replaysSameOperationIdentity() {
        // Given
        String merchantId = "demo-merchant";
        OperationDigest keyHash = new OperationDigest("a".repeat(64));
        OperationDigest inputHash = new OperationDigest("b".repeat(64));
        UUID resultId = UUID.randomUUID();
        PspOperation operation = new PspOperation(merchantId, PspOperationType.AUTHORIZE, keyHash,
                inputHash, resultId, Instant.parse("2027-01-01T00:00:00Z"));
        // When
        UUID replayed = operation.replay(merchantId, PspOperationType.AUTHORIZE, keyHash, inputHash);
        // Then
        Assertions.assertThat(replayed).isEqualTo(resultId);
        Assertions.assertThat(operation.toString()).doesNotContain(keyHash.value());
    }

    @Test
    @DisplayName("同じキーで別入力または別商店・操作の結果を取得できない")
    void rejectsInputAndScopeConflicts() {
        // Given
        String merchantId = "demo-merchant";
        OperationDigest keyHash = new OperationDigest("a".repeat(64));
        OperationDigest inputHash = new OperationDigest("b".repeat(64));
        PspOperation operation = new PspOperation(merchantId, PspOperationType.AUTHORIZE, keyHash,
                inputHash, UUID.randomUUID(), Instant.parse("2027-01-01T00:00:00Z"));
        // When
        Throwable inputFailure = Assertions.catchThrowable(() -> operation.replay(merchantId, PspOperationType.AUTHORIZE,
                keyHash, new OperationDigest("c".repeat(64))));
        Throwable merchantFailure = Assertions.catchThrowable(() -> operation.replay("other-merchant",
                PspOperationType.AUTHORIZE, keyHash, inputHash));
        Throwable operationFailure = Assertions.catchThrowable(() -> operation.replay(merchantId, PspOperationType.CAPTURE,
                keyHash, inputHash));
        // Then
        Assertions.assertThat(inputFailure).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(merchantFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(operationFailure).isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    @DisplayName("冪等操作復元時も不正な商店識別子を拒否する")
    void validatesMerchantIdentifierOnRehydration() {
        // Given
        OperationDigest keyHash = new OperationDigest("a".repeat(64));
        OperationDigest inputHash = new OperationDigest("b".repeat(64));
        UUID resultId = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        String maximumMerchantId = "🛍".repeat(128);
        // When
        PspOperation valid = new PspOperation(maximumMerchantId, PspOperationType.AUTHORIZE,
                keyHash, inputHash, resultId, now);
        Throwable missingMerchant = Assertions.catchThrowable(() -> new PspOperation(null,
                PspOperationType.AUTHORIZE, keyHash, inputHash, resultId, now));
        Throwable tooLongMerchant = Assertions.catchThrowable(() -> new PspOperation(maximumMerchantId + "x",
                PspOperationType.AUTHORIZE, keyHash, inputHash, resultId, now));
        // Then
        Assertions.assertThat(valid.merchantId()).isEqualTo(maximumMerchantId);
        Assertions.assertThat(missingMerchant).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(tooLongMerchant).isInstanceOf(IllegalArgumentException.class);
    }
}
