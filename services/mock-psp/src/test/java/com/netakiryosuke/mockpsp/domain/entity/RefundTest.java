package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RefundTest {
    private static final RefundId REFUND_ID = new RefundId(UUID.fromString("0195f8ab-1234-7000-8000-000000000003"));
    private static final CaptureId CAPTURE_ID = new CaptureId(UUID.fromString("0195f8ab-1234-7000-8000-000000000002"));
    private static final String MERCHANT_ID = "fixture-merchant";
    private static final MerchantRefundReference REFERENCE = new MerchantRefundReference(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000004"));
    private static final Money AMOUNT = new Money(1000, Money.Currency.JPY);
    private static final Instant EFFECTIVE_AT = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("遅延成功の返金は確定時刻から成功し元取引と金額を維持する")
    void resolvesPendingSuccessAtBoundary() {
        // Given
        OperationDecision decision = new OperationDecision(OperationOutcome.SUCCEEDED, EFFECTIVE_AT, null);
        Refund pending = new Refund(REFUND_ID, CAPTURE_ID, MERCHANT_ID, REFERENCE, AMOUNT,
                OperationState.PENDING, decision);
        // When
        Refund resolved = pending.resolve(EFFECTIVE_AT);
        // Then
        Assertions.assertThat(pending.resolve(EFFECTIVE_AT.minusNanos(1))).isSameAs(pending);
        Assertions.assertThat(pending.completedAt()).isNull();
        Assertions.assertThat(pending.failureCode()).isNull();
        Assertions.assertThat(resolved).isEqualTo(new Refund(REFUND_ID, CAPTURE_ID, MERCHANT_ID, REFERENCE, AMOUNT,
                OperationState.SUCCEEDED, decision));
        Assertions.assertThat(resolved.completedAt()).isEqualTo(EFFECTIVE_AT);
        Assertions.assertThat(resolved.failureCode()).isNull();
        Assertions.assertThat(resolved.resolve(EFFECTIVE_AT.plusSeconds(1))).isSameAs(resolved);
    }

    @Test
    @DisplayName("遅延拒否の返金は確定前に失敗コードを返さず確定後の結果を変更しない")
    void resolvesPendingFailureAtBoundary() {
        // Given
        OperationDecision decision = new OperationDecision(OperationOutcome.FAILED, EFFECTIVE_AT, FailureCode.OPERATION_FAILED);
        Refund pending = new Refund(REFUND_ID, CAPTURE_ID, MERCHANT_ID, REFERENCE, AMOUNT,
                OperationState.PENDING, decision);
        // When
        Refund resolved = pending.resolve(EFFECTIVE_AT);
        // Then
        Assertions.assertThat(pending.resolve(EFFECTIVE_AT.minusNanos(1))).isSameAs(pending);
        Assertions.assertThat(pending.completedAt()).isNull();
        Assertions.assertThat(pending.failureCode()).isNull();
        Assertions.assertThat(resolved).isEqualTo(new Refund(REFUND_ID, CAPTURE_ID, MERCHANT_ID, REFERENCE, AMOUNT,
                OperationState.FAILED, decision));
        Assertions.assertThat(resolved.completedAt()).isEqualTo(EFFECTIVE_AT);
        Assertions.assertThat(resolved.failureCode()).isEqualTo(FailureCode.OPERATION_FAILED);
        Assertions.assertThat(resolved.resolve(EFFECTIVE_AT.minusSeconds(1))).isSameAs(resolved);
    }

    @Test
    @DisplayName("確定結果と矛盾する返金状態を拒否する")
    void rejectsConflictingFinalState() {
        // Given
        OperationDecision success = new OperationDecision(OperationOutcome.SUCCEEDED, EFFECTIVE_AT, null);
        OperationDecision failure = new OperationDecision(OperationOutcome.FAILED, EFFECTIVE_AT, FailureCode.OPERATION_FAILED);
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Refund(
                REFUND_ID, CAPTURE_ID, MERCHANT_ID, REFERENCE, AMOUNT, OperationState.FAILED, success));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Refund(
                REFUND_ID, CAPTURE_ID, MERCHANT_ID, REFERENCE, AMOUNT, OperationState.SUCCEEDED, failure));
    }

    @Test
    @DisplayName("元取引や返金参照の欠損と商店識別子の不正を拒否する")
    void rejectsInvalidStoredReferences() {
        // Given
        OperationDecision decision = new OperationDecision(OperationOutcome.SUCCEEDED, EFFECTIVE_AT, null);
        // When・Then
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new Refund(
                REFUND_ID, null, MERCHANT_ID, REFERENCE, AMOUNT, OperationState.PENDING, decision));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new Refund(
                REFUND_ID, CAPTURE_ID, MERCHANT_ID, null, AMOUNT, OperationState.PENDING, decision));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new Refund(
                REFUND_ID, CAPTURE_ID, " ", REFERENCE, AMOUNT, OperationState.PENDING, decision));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new Refund(
                REFUND_ID, CAPTURE_ID, "x".repeat(129), REFERENCE, AMOUNT, OperationState.PENDING, decision));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new RefundId(null));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new MerchantRefundReference(null));
    }

    @Test
    @DisplayName("返金の参照や予定結果を文字列表現に露出しない")
    void redactsRefund() {
        // Given
        Refund pending = new Refund(REFUND_ID, CAPTURE_ID, MERCHANT_ID, REFERENCE, AMOUNT,
                OperationState.PENDING, new OperationDecision(OperationOutcome.FAILED, EFFECTIVE_AT, FailureCode.OPERATION_FAILED));
        // When・Then
        Assertions.assertThat(pending.toString()).isEqualTo("Refund[redacted]");
    }
}
