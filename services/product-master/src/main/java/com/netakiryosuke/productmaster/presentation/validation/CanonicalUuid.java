package com.netakiryosuke.productmaster.presentation.validation;

import java.util.UUID;

public final class CanonicalUuid {
    private CanonicalUuid() {
    }

    public static UUID parse(String value) {
        if (value == null || value.length() != 36) {
            throw new IllegalArgumentException("Invalid canonical UUID");
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid canonical UUID");
        }
        if (!uuid.toString().equals(value)) {
            throw new IllegalArgumentException("Invalid canonical UUID");
        }
        return uuid;
    }
}
