package com.netakiryosuke.productmaster.infrastructure.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

final class PostgresTimestamp {
    private PostgresTimestamp() {
    }

    static OffsetDateTime from(Instant instant) {
        requirePrecision(instant);
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    static void requirePrecision(Instant instant) {
        // TIMESTAMPTZのマイクロ秒境界で保存値が丸められることを防ぐ。
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Timestamp must have microsecond precision");
        }
    }
}
