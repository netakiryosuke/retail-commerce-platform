package com.netakiryosuke.core.domain.valueobject;

import java.util.UUID;

public final class SalesIdentifier {
    private SalesIdentifier() {
    }

    public static void requireNewId(UUID id) {
        if (id == null || id.version() != 7 || id.variant() != 2) {
            throw new IllegalArgumentException("Invalid generated sales identifier");
        }
    }
}
