package com.netakiryosuke.productmaster.domain.validation;

public final class JanCheckDigit {
    private JanCheckDigit() {
    }

    public static boolean matches(String jan) {
        int sum = 0;
        int weight = 3;
        for (int index = jan.length() - 2; index >= 0; index--) {
            sum += (jan.charAt(index) - '0') * weight;
            weight = 4 - weight;
        }
        return (10 - sum % 10) % 10 == jan.charAt(jan.length() - 1) - '0';
    }
}
