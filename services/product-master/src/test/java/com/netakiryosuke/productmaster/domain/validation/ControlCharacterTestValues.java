package com.netakiryosuke.productmaster.domain.validation;

import java.util.List;
import java.util.stream.IntStream;

public final class ControlCharacterTestValues {
    private ControlCharacterTestValues() {
    }

    public static List<String> controls() {
        return IntStream.concat(IntStream.rangeClosed(0, 0x1F), IntStream.rangeClosed(0x7F, 0x9F))
                .mapToObj(Character::toString)
                .toList();
    }

    public static List<String> controlsAtAllPositions() {
        return controls().stream()
                .flatMap(control -> List.of(control + "AB", "A" + control + "B", "AB" + control).stream())
                .toList();
    }

    public static List<String> permittedValues() {
        return List.of(" A B ", "A~B", "A\u00A0B", "A\u200DB", "A\uFEFFB",
                "🛍", "é", "e\u0301", "S", "s", "Ｓ");
    }
}
