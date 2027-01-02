package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.PurchaseAdmissionState;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PurchaseAdmissionTest {
    private static final UUID ADMISSION = UUID.fromString("01944ab0-0000-7000-8000-000000000101");

    @Test
    @DisplayName("受付は未成立補償の確定までは閉鎖されない")
    void preservesAdmissionWhileCompensating() {
        // Given
        PurchaseAdmission admission = PurchaseAdmission.begin(ADMISSION, UUID.randomUUID(), UUID.randomUUID(), "hold");
        // When
        PurchaseAdmission compensating = admission.beginCompensation(0);
        PurchaseAdmission closed = compensating.completeCompensation(1);
        // Then
        Assertions.assertThat(compensating.state()).isEqualTo(PurchaseAdmissionState.COMPENSATING);
        Assertions.assertThat(compensating.operationKey()).isEqualTo(admission.operationKey());
        Assertions.assertThat(closed.state()).isEqualTo(PurchaseAdmissionState.CLOSED);
        Assertions.assertThat(closed.version()).isEqualTo(2);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> compensating.closeWithoutReservation(1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> closed.beginCompensation(2));
    }

    @Test
    @DisplayName("外部予約なしが確定した受付の終了と版競合を検証する")
    void closesOnlyExpectedVersion() {
        // Given
        PurchaseAdmission admission = PurchaseAdmission.begin(ADMISSION, UUID.randomUUID(), UUID.randomUUID(), "hold");
        // When
        PurchaseAdmission closed = admission.closeWithoutReservation(0);
        // Then
        Assertions.assertThat(closed.version()).isEqualTo(1);
        Assertions.assertThat(closed.state()).isEqualTo(PurchaseAdmissionState.CLOSED);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> admission.closeWithoutReservation(1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new PurchaseAdmission(ADMISSION, admission.memberId(), admission.checkoutId(), UUID.randomUUID(),
                        PurchaseAdmissionState.ACTIVE, "hold", 0));
    }
}
