package com.netakiryosuke.core.infrastructure;

public final class DomainDependencyProbe {
    private DomainDependencyProbe() {
    }

    public static String identity(String value) {
        return value;
    }
}
