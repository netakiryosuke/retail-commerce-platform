package com.netakiryosuke.mockpsp.infrastructure.repository;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

final class PspStoredValues {
    private static final Pattern UUID_PATTERN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private PspStoredValues() {
    }

    static <E extends Enum<E>> E enumValue(Class<E> enumType, String value) {
        for (E allowed : enumType.getEnumConstants()) {
            if (Objects.equals(allowed.name(), value)) {
                return allowed;
            }
        }
        // Enum.valueOfの例外は拒否値を含むため、原因として保持できる固定メッセージにする。
        throw new IllegalArgumentException("Invalid persisted PSP enum");
    }

    static UUID uuid(String value) {
        if (value == null || !UUID_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid persisted PSP identifier");
        }
        return UUID.fromString(value);
    }
}
