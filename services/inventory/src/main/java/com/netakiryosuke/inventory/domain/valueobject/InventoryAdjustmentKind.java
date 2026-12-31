package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.InventoryLimits;

public enum InventoryAdjustmentKind {
    RECEIPT,
    CORRECTION;

    public void validateDelta(long quantityDelta) {
        if (quantityDelta < -InventoryLimits.MAX_QUANTITY || quantityDelta > InventoryLimits.MAX_QUANTITY || quantityDelta == 0
                || (this == RECEIPT && quantityDelta < 0)) {
            throw new IllegalArgumentException("Invalid adjustment quantity");
        }
    }
}
