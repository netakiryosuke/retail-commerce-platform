package com.netakiryosuke.core.domain.valueobject;

public final class SalesNumbers {
    public static final long MAX = 9007199254740991L;

    private SalesNumbers() {
    }

    public static long checked(long value) {
        if (value < -MAX || value > MAX) {
            throw new ArithmeticException("Sales integer exceeds supported range");
        }
        return value;
    }

    public static long add(long first, long second) {
        return checked(Math.addExact(first, second));
    }

    public static long multiply(long first, long second) {
        return checked(Math.multiplyExact(first, second));
    }

}
