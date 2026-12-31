package com.netakiryosuke.mockpsp.infrastructure;

// #163 の負例検証専用。マージ禁止。
public final class DomainDependencyProbe {
    private DomainDependencyProbe() {
    }

    public static long preserveAmount(long amount) {
        return amount;
    }
}
