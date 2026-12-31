package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MockVerificationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final PaymentMethodId PAYMENT_METHOD_ID = new PaymentMethodId(UUID.randomUUID());

    @Test
    @DisplayName("確認は5分未満で一度だけ使用でき、使用済みの復元も可能")
    void consumesVerificationBeforeExpiry() {
        // Given
        MockVerification initial = verification();
        Instant beforeExpiry = initial.expiresAt().minusNanos(1);
        // When
        MockVerification consumed = initial.consume(PAYMENT_METHOD_ID, beforeExpiry);
        // Then
        Assertions.assertThat(initial.expiresAt()).isEqualTo(NOW.plusSeconds(300));
        Assertions.assertThat(consumed.usedAt()).isEqualTo(beforeExpiry);
        Assertions.assertThatThrownBy(() -> consumed.consume(PAYMENT_METHOD_ID, beforeExpiry))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("確認期限ちょうどと異なる手段への使用を拒否する")
    void rejectsExpiredOrForeignVerification() {
        // Given
        MockVerification initial = verification();
        // When
        Throwable expiryFailure = Assertions.catchThrowable(() -> initial.consume(PAYMENT_METHOD_ID, initial.expiresAt()));
        Throwable methodFailure = Assertions.catchThrowable(
                () -> initial.consume(new PaymentMethodId(UUID.randomUUID()), NOW));
        // Then
        Assertions.assertThat(expiryFailure).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(methodFailure).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(initial.toString()).doesNotContain(initial.tokenDigest().value());
    }

    private static MockVerification verification() {
        return MockVerification.issue(new VerificationId(UUID.fromString("0195f8ab-1234-7000-8000-000000000004")),
                new OperationDigest("a".repeat(64)), "version-1", PAYMENT_METHOD_ID, NOW);
    }
}
