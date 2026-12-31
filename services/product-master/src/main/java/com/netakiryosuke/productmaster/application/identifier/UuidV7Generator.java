package com.netakiryosuke.productmaster.application.identifier;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

public final class UuidV7Generator {
    private static final long MAX_EPOCH_MILLIS = 0xFFFFFFFFFFFFL;
    private static final long RANDOM_VARIANT_MASK = 0x3FFFFFFFFFFFFFFFL;
    private static final long RFC_VARIANT_BITS = 0x8000000000000000L;
    private final Clock clock;
    private final SecureRandom secureRandom;

    public UuidV7Generator(Clock clock, SecureRandom secureRandom) {
        this.clock = clock;
        this.secureRandom = secureRandom;
    }

    public UUID generate() {
        long epochMillis = clock.instant().toEpochMilli();
        if (epochMillis < 0 || epochMillis > MAX_EPOCH_MILLIS) {
            throw new IllegalStateException("Clock is outside the UUIDv7 timestamp range");
        }
        long versionAndRandom = 0x7000L | secureRandom.nextInt(0x1000);
        long mostSignificantBits = (epochMillis << 16) | versionAndRandom;
        long leastSignificantBits = (secureRandom.nextLong() & RANDOM_VARIANT_MASK) | RFC_VARIANT_BITS;
        return new UUID(mostSignificantBits, leastSignificantBits);
    }
}
