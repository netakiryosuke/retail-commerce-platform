package com.netakiryosuke.productmaster.infrastructure.identity;

import com.netakiryosuke.productmaster.application.port.ProductIdGenerator;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UuidV7ProductIdGeneratorTest {
    @Test
    @DisplayName("指定時刻から標準UUIDv7を発行する")
    void generatesAtSpecifiedTime() {
        // Given
        ProductIdGenerator generator = new UuidV7ProductIdGenerator();
        Instant occurredAt = Instant.parse("2027-01-02T15:00:00.123456Z");
        // When
        UUID generated = generator.generate(occurredAt);
        // Then
        Assertions.assertThat(generated.version()).isEqualTo(7);
        Assertions.assertThat(generated.variant()).isEqualTo(2);
        Assertions.assertThat(generated.getMostSignificantBits() >>> 16).isEqualTo(occurredAt.toEpochMilli());
        Assertions.assertThat(generated.toString()).matches("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    }

    @Test
    @DisplayName("同一時刻に並行発行した一万件が重複せず全件UUIDv7である")
    void generatesDistinctIdsConcurrently() {
        // Given
        ProductIdGenerator generator = new UuidV7ProductIdGenerator();
        Instant occurredAt = Instant.parse("2027-01-02T15:00:00.123456Z");
        // When
        List<UUID> generated = IntStream.range(0, 10_000).parallel()
                .mapToObj(index -> generator.generate(occurredAt)).toList();
        // Then
        Assertions.assertThat(generated).hasSize(10_000).doesNotHaveDuplicates()
                .allSatisfy(id -> {
                    Assertions.assertThat(id.version()).isEqualTo(7);
                    Assertions.assertThat(id.variant()).isEqualTo(2);
                    Assertions.assertThat(id.getMostSignificantBits() >>> 16).isEqualTo(occurredAt.toEpochMilli());
                });
    }

    @Test
    @DisplayName("採番時刻が未指定ならシステム時刻に代替しない")
    void rejectsMissingTime() {
        // Given
        ProductIdGenerator generator = new UuidV7ProductIdGenerator();
        // When
        Throwable thrown = Assertions.catchThrowable(() -> generator.generate(null));
        // Then
        Assertions.assertThat(thrown).isInstanceOf(NullPointerException.class);
    }
}
