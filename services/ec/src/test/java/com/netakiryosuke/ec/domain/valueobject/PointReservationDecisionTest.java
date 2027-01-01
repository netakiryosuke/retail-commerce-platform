package com.netakiryosuke.ec.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PointReservationDecisionTest {

    @Test
    @DisplayName("ポイント予約開始の決定から注文未成立と注文成立の別々の確定状態へ進む")
    void decidesExclusiveOutcomes() {
        // Given
        PointReservationDecision initial = PointReservationDecision.RESERVATION_ALLOWED;

        // When
        PointReservationDecision nonAccepted = initial.decideNonAcceptanceForPointReservation();
        PointReservationDecision accepted = initial.decideOrderAcceptanceForPointReservation();

        // Then
        Assertions.assertThat(nonAccepted).isEqualTo(PointReservationDecision.NON_ACCEPTANCE_DECIDED);
        Assertions.assertThat(accepted).isEqualTo(PointReservationDecision.ORDER_ACCEPTED);
        Assertions.assertThatIllegalStateException()
                .isThrownBy(nonAccepted::decideOrderAcceptanceForPointReservation);
        Assertions.assertThatIllegalStateException()
                .isThrownBy(accepted::decideNonAcceptanceForPointReservation);
    }

    @Test
    @DisplayName("成立済み注文からだけ注文取消のポイント解放決定へ進み未成立決定へ戻さない")
    void decidesAcceptedOrderCancellation() {
        // Given
        PointReservationDecision accepted = PointReservationDecision.ORDER_ACCEPTED;

        // When
        PointReservationDecision cancelled = accepted.decideOrderCancellationForPointReservation();

        // Then
        Assertions.assertThat(cancelled).isEqualTo(PointReservationDecision.ORDER_CANCELLATION_DECIDED);
        Assertions.assertThatIllegalStateException()
                .isThrownBy(cancelled::decideOrderAcceptanceForPointReservation);
        Assertions.assertThatIllegalStateException()
                .isThrownBy(cancelled::decideNonAcceptanceForPointReservation);
        Assertions.assertThatIllegalStateException()
                .isThrownBy(cancelled::decideOrderCancellationForPointReservation);
    }

    @ParameterizedTest
    @EnumSource(PointReservationDecision.class)
    @DisplayName("各決定ではその用途の新規予約・未成立補償・成立注文取消解放だけを許容する")
    void limitsDecisionPurpose(PointReservationDecision decision) {
        // Given
        // When
        // Then
        Assertions.assertThat(decision.permitsNewReservation())
                .isEqualTo(decision == PointReservationDecision.RESERVATION_ALLOWED);
        Assertions.assertThat(decision.permitsNonAcceptanceRelease())
                .isEqualTo(decision == PointReservationDecision.NON_ACCEPTANCE_DECIDED);
        Assertions.assertThat(decision.permitsOrderCancellationRelease())
                .isEqualTo(decision == PointReservationDecision.ORDER_CANCELLATION_DECIDED);
    }

    @ParameterizedTest
    @EnumSource(value = PointReservationDecision.class, names = "RESERVATION_ALLOWED", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("予約許可以外の決定からポイント予約用の成立・未成立決定を再実行しない")
    void rejectsNonInitialReservationDecisions(PointReservationDecision decision) {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalStateException()
                .isThrownBy(decision::decideOrderAcceptanceForPointReservation);
        Assertions.assertThatIllegalStateException()
                .isThrownBy(decision::decideNonAcceptanceForPointReservation);
    }

    @ParameterizedTest
    @EnumSource(value = PointReservationDecision.class, names = "ORDER_ACCEPTED", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("成立していない決定や既に取消決定済みの状態からポイント予約用の注文取消決定を再実行しない")
    void rejectsNonAcceptedCancellation(PointReservationDecision decision) {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalStateException()
                .isThrownBy(decision::decideOrderCancellationForPointReservation);
    }
}
