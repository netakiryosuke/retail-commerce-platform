package com.netakiryosuke.core.domain.valueobject;

import java.time.Instant;
import java.time.LocalDate;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PostingTimeTest {
    @Test
    @DisplayName("業務日をJSTで固定し業務日または計上時刻の不整合を拒否する")
    void validatesPostingChronology() {
        // Given
        Instant atMidnight = Instant.parse("2026-12-30T15:00:00Z");
        Instant posted = Instant.parse("2026-12-31T00:00:00Z");

        // When・Then
        Assertions.assertThat(PostingTime.recorded(atMidnight, posted).businessDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        Assertions.assertThatThrownBy(() -> new PostingTime(LocalDate.of(2026, 12, 30), atMidnight, posted))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> PostingTime.recorded(posted, atMidnight))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
