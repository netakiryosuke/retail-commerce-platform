package com.netakiryosuke.productmaster.application.identifier;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UuidV7GeneratorTest {
    @Test
    @DisplayName("サーバー採番UUIDは時刻48bit・version7・RFC variantを持つ")
    void generatesVersionSevenIdentifier() {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        UuidV7Generator generator = new UuidV7Generator(Clock.fixed(now, ZoneOffset.UTC), new SecureRandom());
        UUID identifier = generator.generate();

        Assertions.assertThat(identifier.version()).isEqualTo(7);
        Assertions.assertThat(identifier.variant()).isEqualTo(2);
        Assertions.assertThat(identifier.getMostSignificantBits() >>> 16).isEqualTo(now.toEpochMilli());
    }

    @Test
    @DisplayName("UUIDv7の48bit時刻に収まらない時計値を拒否する")
    void rejectsOutOfRangeClock() {
        UuidV7Generator generator = new UuidV7Generator(
                Clock.fixed(Instant.ofEpochMilli(-1), ZoneOffset.UTC), new SecureRandom());
        Assertions.assertThatThrownBy(generator::generate).isInstanceOf(IllegalStateException.class);
    }
}
