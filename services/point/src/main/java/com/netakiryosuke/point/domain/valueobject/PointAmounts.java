package com.netakiryosuke.point.domain.valueobject;

public final class PointAmounts {
    public static final long MAX = 9007199254740991L;

    private PointAmounts() {
    }

    public static long checked(long value) {
        if (value < -MAX || value > MAX) {
            throw new ArithmeticException("Point amount exceeds supported range");
        }
        return value;
    }

    public static long positive(long value) {
        if (value <= 0) {
            throw new IllegalArgumentException("Point amount must be positive");
        }
        return checked(value);
    }
}
