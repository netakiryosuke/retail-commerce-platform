package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantId;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AuthorizationTest {
    private static final MerchantId MERCHANT_ID = new MerchantId("mock-merchant");
    private static final PaymentCustomerId CUSTOMER_ID = new PaymentCustomerId(
            UUID.fromString("11111111-1111-4111-8111-111111111111"));
    private static final PaymentMethodId METHOD_ID = new PaymentMethodId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000003"));
    private static final AuthorizationId AUTHORIZATION_ID = new AuthorizationId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000001"));
    private static final CaptureId CAPTURE_ID = new CaptureId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000002"));
    private static final MerchantAttemptId ATTEMPT_ID = new MerchantAttemptId(
            UUID.fromString("33333333-3333-4333-8333-333333333333"));
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Duration VALIDITY = Duration.ofSeconds(60);
    private static final Money AMOUNT = new Money(1000, Money.Currency.JPY);

    @Test
    @DisplayName("遅延オーソリは受付IDを保持し、確定時刻から期限を計算する")
    void resolvesDelayedAuthorization() {
        // Given
        Instant effectiveAt = NOW.plusSeconds(10);
        Authorization pending = accept(customer(MockInstrumentCode.MOCK_VISA), successAt(effectiveAt)).authorization();
        // When
        Authorization before = pending.resolve(effectiveAt.minusNanos(1));
        Authorization authorized = pending.resolve(effectiveAt);
        // Then
        Assertions.assertThat(before).isSameAs(pending);
        Assertions.assertThat(pending.expiresAt()).isNull();
        Assertions.assertThat(authorized.id()).isEqualTo(AUTHORIZATION_ID);
        Assertions.assertThat(authorized.merchantAttemptId()).isEqualTo(ATTEMPT_ID);
        Assertions.assertThat(authorized.authorizedAt()).isEqualTo(effectiveAt);
        Assertions.assertThat(authorized.expiresAt()).isEqualTo(effectiveAt.plus(VALIDITY));
        Assertions.assertThat(authorized.resolve(effectiveAt.plusSeconds(1))).isSameAs(authorized);
    }

    @Test
    @DisplayName("承認と確認トークン消費は同じ結果に含まれ、元確認値を変更しない")
    void returnsConsumedVerification() {
        // Given
        MockVerification verification = verification();
        PaymentCustomer customer = customer(MockInstrumentCode.MOCK_VISA);
        // When
        AuthorizationAcceptance accepted = Authorization.accept(AUTHORIZATION_ID, customer, MERCHANT_ID,
                METHOD_ID, ATTEMPT_ID, AMOUNT, verification, successAt(NOW), NOW);
        // Then
        Assertions.assertThat(accepted.authorization().state()).isEqualTo(AuthorizationState.AUTHORIZED);
        Assertions.assertThat(accepted.consumedVerification().usedAt()).isEqualTo(NOW);
        Assertions.assertThat(verification.usedAt()).isNull();
    }

    @Test
    @DisplayName("拒否fixtureは予定拒否確定までPENDINGで、拒否後は期限や与信時刻を持たない")
    void resolvesDeclinedAuthorization() {
        // Given
        Instant effectiveAt = NOW.plusSeconds(10);
        AuthorizationDecision decision = new AuthorizationDecision(
                AuthorizationOutcome.DECLINED, effectiveAt, null, FailureCode.DECLINED);
        Authorization pending = accept(customer(MockInstrumentCode.MOCK_DECLINE), decision).authorization();
        // When
        Authorization declined = pending.resolve(effectiveAt);
        // Then
        Assertions.assertThat(pending.failureCode()).isNull();
        Assertions.assertThat(declined.state()).isEqualTo(AuthorizationState.DECLINED);
        Assertions.assertThat(declined.authorizedAt()).isNull();
        Assertions.assertThat(declined.expiresAt()).isNull();
        Assertions.assertThat(declined.failureCode()).isEqualTo(FailureCode.DECLINED);
    }

    @Test
    @DisplayName("結果未確定のオーソリにはcaptureもvoidも開始できない")
    void rejectsOperationsWhileAuthorizationPending() {
        // Given
        Authorization pending = accept(customer(MockInstrumentCode.MOCK_VISA),
                successAt(NOW.plusSeconds(10))).authorization();
        // When
        OperationDecision decision = succeededAt(NOW);
        // Then
        Assertions.assertThatThrownBy(() -> pending.beginCapture(CAPTURE_ID, AMOUNT, decision, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> pending.beginVoid(decision, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("capture開始後に期限を越えても結果不明のまま保持し、遅延成功を確定する")
    void capturesAfterExpiryOnlyIfPreviouslyAccepted() {
        // Given
        Authorization authorized = authorized();
        Instant expiresAt = authorized.expiresAt();
        Instant acceptedAt = expiresAt.minusNanos(1);
        Instant completedAt = expiresAt.plusSeconds(10);
        // When
        Authorization pending = authorized.beginCapture(CAPTURE_ID, AMOUNT, succeededAt(completedAt), acceptedAt);
        Authorization expiredObservation = pending.resolve(expiresAt);
        Authorization captured = pending.resolve(completedAt);
        // Then
        Assertions.assertThat(expiredObservation.state()).isEqualTo(AuthorizationState.CAPTURE_PENDING);
        Assertions.assertThat(captured.state()).isEqualTo(AuthorizationState.CAPTURED);
        Assertions.assertThat(captured.capture().id()).isEqualTo(CAPTURE_ID);
        Assertions.assertThat(captured.capture().acceptedAt()).isEqualTo(acceptedAt);
        Assertions.assertThat(captured.capture().completedAt()).isEqualTo(completedAt);
        Assertions.assertThatThrownBy(() -> pending.beginVoid(succeededAt(expiresAt), expiresAt))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> captured.beginVoid(succeededAt(completedAt), completedAt))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("期限ちょうどで新規captureを拒否し、voidは未実行の確定結果を返す")
    void rejectsCaptureAtExpiryAndResolvesNoActionVoid() {
        // Given
        Authorization authorized = authorized();
        Instant expiry = authorized.expiresAt();
        // When
        Authorization expired = authorized.resolve(expiry);
        Authorization voidNotRequired = expired.beginVoid(succeededAt(expiry), expiry);
        // Then
        Assertions.assertThat(expired.state()).isEqualTo(AuthorizationState.EXPIRED);
        Assertions.assertThatThrownBy(() -> authorized.beginCapture(CAPTURE_ID, AMOUNT, succeededAt(expiry), expiry))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(voidNotRequired.state()).isEqualTo(AuthorizationState.EXPIRED);
        Assertions.assertThat(voidNotRequired.authorizationVoid().state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(voidNotRequired.capture()).isNull();
    }

    @Test
    @DisplayName("全額でないcaptureを拒否し、成功したcaptureは一件だけ")
    void rejectsPartialOrDuplicateCapture() {
        // Given
        Authorization authorized = authorized();
        Money partial = new Money(999, Money.Currency.JPY);
        // When
        Authorization captured = authorized.beginCapture(CAPTURE_ID, AMOUNT, succeededAt(NOW), NOW);
        // Then
        Assertions.assertThatThrownBy(() -> authorized.beginCapture(CAPTURE_ID, partial, succeededAt(NOW), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(captured.state()).isEqualTo(AuthorizationState.CAPTURED);
        Assertions.assertThatThrownBy(() -> captured.beginCapture(CAPTURE_ID, AMOUNT, succeededAt(NOW), NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("voidが未確定・成功の間はcaptureと排他になる")
    void excludesCaptureAfterVoidClaim() {
        // Given
        Authorization authorized = authorized();
        Instant completedAt = NOW.plusSeconds(5);
        // When
        Authorization pending = authorized.beginVoid(succeededAt(completedAt), NOW);
        Authorization voided = pending.resolve(completedAt);
        // Then
        Assertions.assertThat(pending.state()).isEqualTo(AuthorizationState.VOID_PENDING);
        Assertions.assertThat(voided.state()).isEqualTo(AuthorizationState.VOIDED);
        Assertions.assertThatThrownBy(() -> pending.beginCapture(CAPTURE_ID, AMOUNT, succeededAt(NOW), NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> voided.beginCapture(CAPTURE_ID, AMOUNT,
                        succeededAt(completedAt), completedAt)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("明確なcapture拒否は履歴を保持し、期限内でも別キーによるcaptureを再実行しない")
    void retainsFailedCaptureAndBlocksSecondCapture() {
        // Given
        Authorization authorized = authorized();
        Instant completedAt = NOW.plusSeconds(5);
        OperationDecision declined = new OperationDecision(OperationOutcome.FAILED, completedAt, FailureCode.OPERATION_FAILED);
        // When
        Authorization failed = authorized.beginCapture(CAPTURE_ID, AMOUNT, declined, NOW).resolve(completedAt);
        // Then
        Assertions.assertThat(failed.state()).isEqualTo(AuthorizationState.AUTHORIZED);
        Assertions.assertThat(failed.capture().state()).isEqualTo(OperationState.FAILED);
        Assertions.assertThat(failed.capture().failureCode()).isEqualTo(FailureCode.OPERATION_FAILED);
        Assertions.assertThatThrownBy(() -> failed.beginCapture(CAPTURE_ID, AMOUNT,
                succeededAt(completedAt), completedAt)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("期限後にvoidの明確失敗が確定した場合はEXPIREDへ移る")
    void resolvesVoidFailureAfterExpiry() {
        // Given
        Authorization authorized = authorized();
        Instant completion = authorized.expiresAt().plusSeconds(1);
        OperationDecision failure = new OperationDecision(OperationOutcome.FAILED, completion, FailureCode.OPERATION_FAILED);
        // When
        Authorization expired = authorized.beginVoid(failure, NOW).resolve(completion);
        // Then
        Assertions.assertThat(expired.state()).isEqualTo(AuthorizationState.EXPIRED);
        Assertions.assertThat(expired.authorizationVoid().state()).isEqualTo(OperationState.FAILED);
    }

    @Test
    @DisplayName("永続復元時もcaptureとvoidの両方を成功状態として保持できない")
    void rejectsContradictoryRehydration() {
        // Given
        Authorization authorized = authorized();
        Capture captured = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT, OperationState.SUCCEEDED, NOW, succeededAt(NOW));
        AuthorizationVoid voided = new AuthorizationVoid(AUTHORIZATION_ID, OperationState.SUCCEEDED, succeededAt(NOW));
        // When
        Throwable failure = Assertions.catchThrowable(() -> new Authorization(AUTHORIZATION_ID, METHOD_ID, MERCHANT_ID,
                ATTEMPT_ID, AMOUNT, AuthorizationState.CAPTURED, authorized.decision(), authorized.expiresAt(), 2,
                voided, captured));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("未確定時に復元して設定の有効期間が変わっても受付時の予定期限を維持する")
    void retainsPlannedExpiryAcrossRehydration() {
        // Given
        Instant effectiveAt = NOW.plusSeconds(10);
        Authorization pending = accept(customer(MockInstrumentCode.MOCK_VISA), successAt(effectiveAt)).authorization();
        AuthorizationDecision storedDecision = new AuthorizationDecision(pending.decision().outcome(),
                pending.decision().effectiveAt(), pending.decision().plannedExpiresAt(), pending.decision().failureCode());
        Authorization restored = new Authorization(AUTHORIZATION_ID, METHOD_ID, MERCHANT_ID, ATTEMPT_ID,
                AMOUNT, AuthorizationState.PENDING, storedDecision, null, pending.version(), null, null);
        // When
        AuthorizationDecision newConfiguration = AuthorizationDecision.authorized(effectiveAt, Duration.ofSeconds(1));
        Authorization resolved = restored.resolve(effectiveAt);
        // Then
        Assertions.assertThat(restored.expiresAt()).isNull();
        Assertions.assertThat(resolved.expiresAt()).isEqualTo(effectiveAt.plus(VALIDITY));
        Assertions.assertThat(resolved.expiresAt()).isNotEqualTo(newConfiguration.plannedExpiresAt());
    }

    @Test
    @DisplayName("復元時はcapture受付が与信期限未満であったことを要求し、遅延完了は許容する")
    void validatesPersistedCaptureClaimTime() {
        // Given
        Authorization authorized = authorized();
        Instant expiry = authorized.expiresAt();
        Instant completedAt = expiry.plusSeconds(10);
        Capture timely = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT, OperationState.SUCCEEDED,
                expiry.minusNanos(1), succeededAt(completedAt));
        Capture lateClaim = new Capture(CAPTURE_ID, AUTHORIZATION_ID, AMOUNT, OperationState.SUCCEEDED,
                expiry, succeededAt(completedAt));
        // When
        Authorization restored = new Authorization(AUTHORIZATION_ID, METHOD_ID, MERCHANT_ID, ATTEMPT_ID,
                AMOUNT, AuthorizationState.CAPTURED, authorized.decision(), expiry, 2, null, timely);
        Throwable failure = Assertions.catchThrowable(() -> new Authorization(AUTHORIZATION_ID, METHOD_ID,
                MERCHANT_ID, ATTEMPT_ID, AMOUNT, AuthorizationState.CAPTURED, authorized.decision(),
                expiry, 2, null, lateClaim));
        // Then
        Assertions.assertThat(restored.capture().completedAt()).isEqualTo(completedAt);
        Assertions.assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("確認消費時刻と与信受付時刻が一致しない結果や確定より後の受付を復元しない")
    void validatesAcceptanceTimeAndVerificationConsumption() {
        // Given
        Authorization authorized = authorized();
        Instant later = NOW.plusSeconds(1);
        MockVerification laterConsumed = verification().consume(METHOD_ID, later);
        MockVerification acceptedVerification = verification().consume(METHOD_ID, NOW);
        // When
        AuthorizationAcceptance accepted = new AuthorizationAcceptance(authorized, acceptedVerification, NOW);
        Throwable differentConsumption = Assertions.catchThrowable(
                () -> new AuthorizationAcceptance(authorized, laterConsumed, NOW));
        Throwable acceptanceAfterEffective = Assertions.catchThrowable(
                () -> new AuthorizationAcceptance(authorized, laterConsumed, later));
        // Then
        Assertions.assertThat(accepted.acceptedAt()).isEqualTo(accepted.consumedVerification().usedAt());
        Assertions.assertThat(differentConsumption).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(acceptanceAfterEffective).isInstanceOf(IllegalArgumentException.class);
    }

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

    private static Authorization authorized() {
        return accept(customer(MockInstrumentCode.MOCK_VISA), successAt(NOW)).authorization();
    }

    private static AuthorizationAcceptance accept(PaymentCustomer customer, AuthorizationDecision decision) {
        return Authorization.accept(AUTHORIZATION_ID, customer, MERCHANT_ID, METHOD_ID, ATTEMPT_ID,
                AMOUNT, verification(), decision, NOW);
    }

    private static PaymentCustomer customer(MockInstrumentCode code) {
        return new PaymentCustomer(CUSTOMER_ID, MERCHANT_ID, new MerchantCustomerReference(UUID.randomUUID()),
                List.of(PaymentMethod.register(METHOD_ID, CUSTOMER_ID, code, NOW)));
    }

    private static MockVerification verification() {
        return MockVerification.issue(new VerificationId(UUID.fromString("0195f8ab-1234-7000-8000-000000000004")), new OperationDigest("a".repeat(64)),
                "demo-key-version", METHOD_ID, NOW);
    }

    private static AuthorizationDecision successAt(Instant effectiveAt) {
        return AuthorizationDecision.authorized(effectiveAt, VALIDITY);
    }

    private static OperationDecision succeededAt(Instant effectiveAt) {
        return new OperationDecision(OperationOutcome.SUCCEEDED, effectiveAt, null);
    }
}
