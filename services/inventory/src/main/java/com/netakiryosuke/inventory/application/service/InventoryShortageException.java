package com.netakiryosuke.inventory.application.service;

import com.netakiryosuke.inventory.domain.valueobject.InventoryShortage;
import java.util.List;

public final class InventoryShortageException extends RuntimeException {
    private final List<InventoryShortage> shortages;

    public InventoryShortageException(List<InventoryShortage> shortages) {
        super("Insufficient inventory");
        this.shortages = List.copyOf(shortages);
    }

    public List<InventoryShortage> shortages() {
        return shortages;
    }
}
