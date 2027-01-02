package com.netakiryosuke.inventory.application.port;

import java.util.UUID;

public interface InventoryIdentifierGenerator {
    UUID generate();
}
