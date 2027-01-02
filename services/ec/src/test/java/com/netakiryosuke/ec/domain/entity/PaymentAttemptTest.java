package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptOperation;
import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptState;
import com.netakiryosuke.ec.domain.valueobject.PointReservationDecision;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentAttemptTest {
    private final UUID attemptId = UUID.fromString("01932b00-0000-7000-8000-000000000001");
    private final UUID candidateId = UUID.fromString("01932b00-0000-7000-8000-000000000002");
    private final UUID checkoutId = UUID.randomUUID();
    private final UUID quoteId = UUID.randomUUID();
    private final UUID methodId = UUID.randomUUID();
    private final UUID authorizationId = UUID.randomUUID();
    private final UUID reservationId = UUID.randomUUID();
    private final UUID leaseId = UUID.randomUUID();
    private final Instant now = Instant.parse("2027-01-02T00:00:00Z");
    private final Instant leaseUntil = now.plusSeconds(10);

    @Test
    @DisplayName("ポイント予約・与信・正式引当後にだけ成立し、試行と固定条件を保持する")
    void acceptsOnlyAfterFinalizing() {
        // Given
        Map<PaymentAttemptOperation, String> keys = keys();
        PaymentAttempt attempt = start(900, 100, methodId, keys).acquireLease(leaseId, now, leaseUntil, 0);
        keys.clear();
        // When
        PaymentAttempt reserved = attempt.recordPointReservation(reservationId, leaseId, now, 1);
        PaymentAttempt authorized = reserved.recordAuthorization(authorizationId, leaseId, now, 2);
        PaymentAttempt finalizing = authorized.beginFinalizing(leaseId, now, 3);
        PaymentAttempt accepted = finalizing.accept(leaseId, now, 4);
        // Then
        Assertions.assertThat(attempt.orderId()).isNull();
        Assertions.assertThat(authorized.orderId()).isNull();
        Assertions.assertThat(finalizing.orderId()).isNull();
        Assertions.assertThat(accepted.orderId()).isEqualTo(candidateId);
        Assertions.assertThat(accepted.state()).isEqualTo(PaymentAttemptState.ACCEPTED);
        Assertions.assertThat(accepted.pointReservationDecision()).isEqualTo(PointReservationDecision.ORDER_ACCEPTED);
        Assertions.assertThat(accepted.id()).isEqualTo(attemptId);
        Assertions.assertThat(accepted.checkoutId()).isEqualTo(checkoutId);
        Assertions.assertThat(accepted.quoteId()).isEqualTo(quoteId);
        Assertions.assertThat(accepted.quoteVersion()).isEqualTo(7);
        Assertions.assertThat(accepted.chargeYen()).isEqualTo(900);
        Assertions.assertThat(accepted.points()).isEqualTo(100);
        Assertions.assertThat(accepted.paymentMethodId()).isEqualTo(methodId);
        Assertions.assertThat(accepted.pspAuthorizationId()).isEqualTo(authorizationId);
        Assertions.assertThat(accepted.pointReservationId()).isEqualTo(reservationId);
        Assertions.assertThat(accepted.externalOperationKeys()).isEqualTo(keys());
        Assertions.assertThat(accepted.createdAt()).isEqualTo(now);
        Assertions.assertThat(accepted.processLeaseId()).isNull();
        Assertions.assertThat(accepted.version()).isEqualTo(5);
        Assertions.assertThatThrownBy(() -> accepted.externalOperationKeys().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> accepted.decideNonAcceptance(leaseId, now, 5));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> authorized.accept(leaseId, now, 3));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                attempt.recordAuthorization(authorizationId, leaseId, now, 1));
    }

    @Test
    @DisplayName("全額ポイントや無料商品ではカード操作なしで進み、ポイント予約を省略できない")
    void zeroCardCharge() {
        // Given
        PaymentAttempt pointsOnly = start(0, 100, null, keys()).acquireLease(leaseId, now, leaseUntil, 0);
        PaymentAttempt free = start(0, 0, null, keys()).acquireLease(leaseId, now, leaseUntil, 0);
        // When
        PaymentAttempt accepted = pointsOnly.recordPointReservation(reservationId, leaseId, now, 1)
                .confirmNoCardCharge(leaseId, now, 2).beginFinalizing(leaseId, now, 3).accept(leaseId, now, 4);
        // Then
        Assertions.assertThat(accepted.pspAuthorizationId()).isNull();
        Assertions.assertThat(accepted.state()).isEqualTo(PaymentAttemptState.ACCEPTED);
        Assertions.assertThat(free.confirmNoCardCharge(leaseId, now, 1).beginFinalizing(leaseId, now, 2)
                .accept(leaseId, now, 3).pointReservationDecision()).isEqualTo(PointReservationDecision.NOT_REQUIRED);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> pointsOnly.confirmNoCardCharge(leaseId, now, 1));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                free.recordAuthorization(authorizationId, leaseId, now, 1));
    }

    @Test
    @DisplayName("応答不明のままでは成立も失敗確定もできず同じキーの成功を追跡する")
    void unknownRetainsSameAttempt() {
        // Given
        PaymentAttempt attempt = start(900, 0, methodId, keys()).acquireLease(leaseId, now, leaseUntil, 0);
        // When
        PaymentAttempt unknown = attempt.markUnknown(leaseId, now, 1);
        PaymentAttempt authorized = unknown.recordAuthorization(authorizationId, leaseId, now, 2);
        // Then
        Assertions.assertThat(unknown.state()).isEqualTo(PaymentAttemptState.UNKNOWN);
        Assertions.assertThat(unknown.externalOperationKeys()).isEqualTo(attempt.externalOperationKeys());
        Assertions.assertThat(authorized.id()).isEqualTo(attempt.id());
        Assertions.assertThat(authorized.state()).isEqualTo(PaymentAttemptState.AUTHORIZED);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> unknown.completeFailure(leaseId, now, 2));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> unknown.beginFinalizing(leaseId, now, 2));
    }

    @Test
    @DisplayName("非成立決定は不可逆で遅延成功を記録しても注文は復活せず取消に進む")
    void compensatesLateSuccess() {
        // Given
        PaymentAttempt unknown = start(900, 100, methodId, keys()).acquireLease(leaseId, now, leaseUntil, 0)
                .markUnknown(leaseId, now, 1);
        // When
        PaymentAttempt compensating = unknown.decideNonAcceptance(leaseId, now, 2);
        PaymentAttempt latePoint = compensating.recordPointReservation(reservationId, leaseId, now, 3);
        PaymentAttempt lateCard = latePoint.recordAuthorization(authorizationId, leaseId, now, 4);
        PaymentAttempt voided = lateCard.completeVoid(leaseId, now, 5);
        // Then
        Assertions.assertThat(lateCard.state()).isEqualTo(PaymentAttemptState.VOID_PENDING);
        Assertions.assertThat(lateCard.pointReservationDecision()).isEqualTo(PointReservationDecision.NON_ACCEPTANCE_DECIDED);
        Assertions.assertThat(lateCard.externalOperationKeys()).isEqualTo(unknown.externalOperationKeys());
        Assertions.assertThat(voided.state()).isEqualTo(PaymentAttemptState.VOIDED);
        Assertions.assertThat(voided.orderId()).isNull();
        Assertions.assertThat(voided.processLeaseId()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(() -> lateCard.completeFailure(leaseId, now, 5));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> lateCard.beginFinalizing(leaseId, now, 5));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> lateCard.accept(leaseId, now, 5));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                lateCard.recordPointReservation(UUID.randomUUID(), leaseId, now, 5));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                lateCard.recordAuthorization(UUID.randomUUID(), leaseId, now, 5));
    }

    @Test
    @DisplayName("明確な未実行・拒否と必要補償を確定した試行は失敗終端となる")
    void confirmedFailure() {
        // Given
        PaymentAttempt attempt = start(900, 0, methodId, keys()).acquireLease(leaseId, now, leaseUntil, 0);
        // When
        PaymentAttempt failed = attempt.decideNonAcceptance(leaseId, now, 1).completeFailure(leaseId, now, 2);
        // Then
        Assertions.assertThat(failed.state()).isEqualTo(PaymentAttemptState.FAILED);
        Assertions.assertThat(failed.orderId()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(() -> failed.acquireLease(leaseId, now, leaseUntil, 3));
    }

    @Test
    @DisplayName("処理権期限境界と版競合を排除し旧担当の遅延応答を拒否する")
    void leaseFencesOldResponses() {
        // Given
        UUID nextLeaseId = UUID.randomUUID();
        PaymentAttempt attempt = start(900, 0, methodId, keys()).acquireLease(leaseId, now, leaseUntil, 0);
        // When
        PaymentAttempt next = attempt.acquireLease(nextLeaseId, leaseUntil, leaseUntil.plusSeconds(10), 1);
        // Then
        Assertions.assertThat(next.externalOperationKeys()).isEqualTo(attempt.externalOperationKeys());
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                attempt.acquireLease(nextLeaseId, now, leaseUntil, 1));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                attempt.recordAuthorization(authorizationId, leaseId, leaseUntil, 1));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                next.recordAuthorization(authorizationId, leaseId, leaseUntil, 2));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                next.recordAuthorization(authorizationId, nextLeaseId, leaseUntil, 1));
        Assertions.assertThat(next.recordAuthorization(authorizationId, nextLeaseId, leaseUntil, 2).state())
                .isEqualTo(PaymentAttemptState.AUTHORIZED);
    }

    @Test
    @DisplayName("金額・参照・操作キー制約を直接生成時にも検証する")
    void invalidInputs() {
        // Given
        Map<PaymentAttemptOperation, String> incomplete = new EnumMap<>(keys());
        incomplete.remove(PaymentAttemptOperation.AUTHORIZE);
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(-1, 0, methodId, keys()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(9_007_199_254_740_992L, 0, methodId, keys()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, -1, methodId, keys()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, null, keys()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(0, 100, methodId, keys()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, incomplete));
        Map<PaymentAttemptOperation, String> invalid = keys();
        invalid.put(PaymentAttemptOperation.AUTHORIZE, "");
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, invalid));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new PaymentAttempt(attemptId, checkoutId, candidateId, PaymentAttemptState.ACCEPTED, quoteId,
                        7, 900, 100, methodId, authorizationId, reservationId, PointReservationDecision.NON_ACCEPTANCE_DECIDED,
                        keys(), null, null, 0, now));
    }

    @Test
    @DisplayName("操作キーのnull・NUL・不正なサロゲート・129コードポイントを拒否し128を許容する")
    void rejectsInvalidOperationKeys() {
        // Given
        Map<PaymentAttemptOperation, String> keys = new HashMap<>(keys());
        // When・Then
        keys.put(null, "unknown");
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, keys));
        keys.remove(null);
        keys.put(PaymentAttemptOperation.AUTHORIZE, null);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, keys));
        keys.put(PaymentAttemptOperation.AUTHORIZE, "abc" + (char) 0);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, keys));
        keys.put(PaymentAttemptOperation.AUTHORIZE, "abc" + Character.MIN_SURROGATE);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, keys));
        keys.put(PaymentAttemptOperation.AUTHORIZE, "abc" + Character.MAX_SURROGATE);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, keys));
        keys.put(PaymentAttemptOperation.AUTHORIZE, "𠮷".repeat(129));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> start(100, 0, methodId, keys));
        keys.put(PaymentAttemptOperation.AUTHORIZE, "𠮷".repeat(128));
        Assertions.assertThat(start(100, 0, methodId, keys).externalOperationKeys())
                .containsEntry(PaymentAttemptOperation.AUTHORIZE, "𠮷".repeat(128));
    }

    private PaymentAttempt start(long charge, long points, UUID paymentMethodId, Map<PaymentAttemptOperation, String> keys) {
        return PaymentAttempt.start(attemptId, checkoutId, candidateId, quoteId, 7, charge, points, paymentMethodId, keys, now);
    }

    private Map<PaymentAttemptOperation, String> keys() {
        Map<PaymentAttemptOperation, String> result = new EnumMap<>(PaymentAttemptOperation.class);
        for (PaymentAttemptOperation operation : PaymentAttemptOperation.values()) {
            result.put(operation, "attempt-" + operation.name());
        }
        return result;
    }
}
