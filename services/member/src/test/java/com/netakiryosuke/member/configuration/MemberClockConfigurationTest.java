package com.netakiryosuke.member.configuration;

import java.time.Clock;
import java.time.ZoneId;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberClockConfigurationTest {
    @Test
    @DisplayName("会員基盤のClockは日本標準時を使用する")
    void memberClockZone() {
        // Given
        MemberClockConfiguration configuration = new MemberClockConfiguration();
        // When
        Clock clock = configuration.memberClock();
        // Then
        Assertions.assertThat(clock.getZone()).isEqualTo(ZoneId.of("Asia/Tokyo"));
    }
}
