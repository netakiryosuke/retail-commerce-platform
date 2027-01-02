package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CaptureTest {
    private static final AuthorizationId AUTHORIZATION_ID = new AuthorizationId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000001"));
    private static final CaptureId CAPTURE_ID = new CaptureId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000002"));
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Money AMOUNT = new Money(1000, Money.Currency.JPY);

    @Test
    @DisplayName("capture確定時刻は受付時刻より前に設定できない")
    void rejectsCaptureOutcomeBeforeClaim() {
        // Given
        Instant claimedAt = NOW.plusSeconds(1);
        // When
        Throwable failure = Assertions.catchThrowable(() -> new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.SUCCEEDED, claimedAt, succeededAt(NOW)));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("確定済みと結果未確定の返金額を差し引いた残りの枠まで返金できる")
    void limitsRefundToUnreservedCaptureAmount() {
        // Given
        Capture captured = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.SUCCEEDED, NOW, succeededAt(NOW));
        // When・Then
        Assertions.assertThat(captured.canRefund(new Money(500, Money.Currency.JPY), 300, 200)).isTrue();
        Assertions.assertThat(captured.canRefund(new Money(501, Money.Currency.JPY), 300, 200)).isFalse();
        Assertions.assertThat(captured.canRefund(AMOUNT, 0, 0)).isTrue();
        Assertions.assertThat(captured.canRefund(new Money(1, Money.Currency.JPY), 1000, 0)).isFalse();
        Assertions.assertThat(captured.canRefund(new Money(1, Money.Currency.JPY), 0, 1000)).isFalse();
    }

    @Test
    @DisplayName("未確定または失敗したcaptureに対して返金できない")
    void requiresSucceededCapture() {
        // Given
        Capture pending = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.PENDING, NOW, succeededAt(NOW.plusSeconds(1)));
        Capture failed = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.FAILED, NOW, new OperationDecision(OperationOutcome.FAILED, NOW, FailureCode.OPERATION_FAILED));
        // When・Then
        Assertions.assertThat(failed.canRefund(new Money(1, Money.Currency.JPY), 0, 0)).isFalse();
        Assertions.assertThat(pending.canRefund(new Money(1, Money.Currency.JPY), 0, 0)).isFalse();
    }

    @Test
    @DisplayName("不正な返金累計と上限を超える累計を拒否する")
    void rejectsInconsistentRefundAmounts() {
        // Given
        Capture captured = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.SUCCEEDED, NOW, succeededAt(NOW));
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> captured.canRefund(AMOUNT, -1, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> captured.canRefund(AMOUNT, 0, -1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> captured.canRefund(AMOUNT, 1001, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> captured.canRefund(AMOUNT, 600, 401));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> captured.canRefund(AMOUNT, Long.MAX_VALUE, Long.MAX_VALUE));
    }

    @Test
    @DisplayName("最大金額のcaptureでも残り1円の返金枠を正確に判定する")
    void preservesMaximumCaptureBoundary() {
        // Given
        Money maximum = new Money(9007199254740991L, Money.Currency.JPY);
        Capture captured = new Capture(CAPTURE_ID, AUTHORIZATION_ID, maximum,
                OperationState.SUCCEEDED, NOW, succeededAt(NOW));
        // When・Then
        Assertions.assertThat(captured.canRefund(new Money(1, Money.Currency.JPY), maximum.amount() - 2, 1)).isTrue();
        Assertions.assertThat(captured.canRefund(new Money(2, Money.Currency.JPY), maximum.amount() - 2, 1)).isFalse();
    }

    @Test
    @DisplayName("固定時刻の評価で未確定返金枠を保持し確定失敗時だけ解放する")
    void evaluatesPendingRefundCapacity() {
        // Given
        Capture capture = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.SUCCEEDED, NOW, succeededAt(NOW));
        Refund succeeded = refund(300, OperationState.SUCCEEDED, succeededAt(NOW), "merchant");
        Refund pendingFailure = refund(200, OperationState.PENDING,
                new OperationDecision(OperationOutcome.FAILED, NOW.plusSeconds(1), FailureCode.OPERATION_FAILED),
                "merchant");
        Refund pendingSuccess = refund(100, OperationState.PENDING, succeededAt(NOW.plusSeconds(1)), "merchant");
        List<Refund> history = List.of(succeeded, pendingFailure, pendingSuccess);
        // When・Then
        Assertions.assertThat(capture.canRefund(new Money(400, Money.Currency.JPY), "merchant", history, NOW)).isTrue();
        Assertions.assertThat(capture.canRefund(new Money(401, Money.Currency.JPY), "merchant", history, NOW)).isFalse();
        Assertions.assertThat(capture.canRefund(new Money(600, Money.Currency.JPY), "merchant", history, NOW.plusSeconds(1))).isTrue();
        Assertions.assertThat(capture.canRefund(new Money(601, Money.Currency.JPY), "merchant", history, NOW.plusSeconds(1))).isFalse();
    }

    @Test
    @DisplayName("返金履歴の商店不一致、重複、累計超過は返金枠として扱わない")
    void rejectsInconsistentRefundHistory() {
        // Given
        Capture capture = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.SUCCEEDED, NOW, succeededAt(NOW));
        Refund succeeded = refund(600, OperationState.SUCCEEDED, succeededAt(NOW), "merchant");
        Refund another = refund(600, OperationState.SUCCEEDED, succeededAt(NOW), "merchant");
        Refund foreign = refund(1, OperationState.SUCCEEDED, succeededAt(NOW), "other");
        // When・Then
        for (List<Refund> history : List.of(List.of(succeeded, succeeded), List.of(succeeded, another), List.of(foreign))) {
            Assertions.assertThatIllegalArgumentException().isThrownBy(
                    () -> capture.canRefund(new Money(1, Money.Currency.JPY), "merchant", history, NOW));
        }
    }

    @Test
    @DisplayName("確定失敗の返金であっても元capture額を超える不正な履歴は拒否する")
    void rejectsExcessiveFailedRefundHistory() {
        // Given
        Capture capture = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT,
                OperationState.SUCCEEDED, NOW, succeededAt(NOW));
        Refund excessive = refund(1001, OperationState.FAILED,
                new OperationDecision(OperationOutcome.FAILED, NOW, FailureCode.OPERATION_FAILED), "merchant");
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> capture.canRefund(new Money(1, Money.Currency.JPY), "merchant", List.of(excessive), NOW));
    }

    private static Refund refund(long amount, OperationState state, OperationDecision decision, String merchantId) {
        return new Refund(new RefundId(UUID.randomUUID()), CAPTURE_ID, merchantId,
                new MerchantRefundReference(UUID.randomUUID()), new Money(amount, Money.Currency.JPY), state, decision);
    }

    private static OperationDecision succeededAt(Instant effectiveAt) {
        return new OperationDecision(OperationOutcome.SUCCEEDED, effectiveAt, null);
    }
}
