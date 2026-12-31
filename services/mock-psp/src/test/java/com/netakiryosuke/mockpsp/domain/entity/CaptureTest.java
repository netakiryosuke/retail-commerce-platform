package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import java.time.Instant;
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

    private static OperationDecision succeededAt(Instant effectiveAt) {
        return new OperationDecision(OperationOutcome.SUCCEEDED, effectiveAt, null);
    }
}
