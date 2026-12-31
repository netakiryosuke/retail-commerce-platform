package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.util.Objects;

final class StoredMasterValues {
    private StoredMasterValues() {
    }

    static MasterStatus status(String storedValue) {
        if (Objects.equals(storedValue, "ACTIVE")) {
            return MasterStatus.ACTIVE;
        }
        if (Objects.equals(storedValue, "RETIRED")) {
            return MasterStatus.RETIRED;
        }
        throw new IllegalArgumentException("Invalid stored master status");
    }

    static StandardPriceType priceType(String storedValue) {
        if (Objects.equals(storedValue, "INCLUSIVE")) {
            return StandardPriceType.INCLUSIVE;
        }
        if (Objects.equals(storedValue, "EXCLUSIVE")) {
            return StandardPriceType.EXCLUSIVE;
        }
        throw new IllegalArgumentException("Invalid stored standard price type");
    }
}
