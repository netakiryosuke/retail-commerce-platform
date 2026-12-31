package com.netakiryosuke.productmaster.infrastructure;

// 検証専用: DomainからInfrastructureへの意図的な依存を発生させる。このブランチはマージ禁止。
public final class DomainDependencyProbe {
    private DomainDependencyProbe() {
    }

    public static String preserveName(String name) {
        return name;
    }
}
