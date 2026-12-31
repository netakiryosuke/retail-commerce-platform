package com.netakiryosuke.point.domain.entity;

import java.time.Instant;
import java.time.LocalDate;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointValidityPeriodTest {
    @Test
    @DisplayName("JSTの閏日に始まる期限は翌年2月末の終了まで有効")
    void respectsLeapDayExpiry() {
        // Given
        Instant leap = Instant.parse("2028-02-28T15:00:00Z");
        Instant lastInstant = Instant.parse("2029-02-28T14:59:59.999Z");
        Instant expired = Instant.parse("2029-02-28T15:00:00Z");

        // When
        PointValidityPeriod period = PointValidityPeriod.open(1, leap);

        // Then
        Assertions.assertThat(period.lastEarnedOn()).isEqualTo(LocalDate.of(2028, 2, 29));
        Assertions.assertThat(period.validThrough()).isEqualTo(LocalDate.of(2029, 2, 28));
        Assertions.assertThat(period.isExpiredAt(lastInstant)).isFalse();
        Assertions.assertThat(period.isExpiredAt(expired)).isTrue();
    }
}
