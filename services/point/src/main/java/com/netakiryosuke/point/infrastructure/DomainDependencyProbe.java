package com.netakiryosuke.point.infrastructure;

// 検証専用: DomainからInfrastructureへの意図的な依存。このブランチはマージ禁止。
public final class DomainDependencyProbe {
    private DomainDependencyProbe() {
    }

    public static String preserveReservationKey(String reservationKey) {
        return reservationKey;
    }
}
