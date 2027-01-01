package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReturnLine;
import com.netakiryosuke.inventory.domain.valueobject.ReturnId;
import com.netakiryosuke.inventory.domain.valueobject.ShipmentId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record InventoryReturn(
        @NotNull
        @Valid
        ReturnId returnId,
        @NotNull
        @Valid
        ShipmentId originalShipmentId,
        @NotNull
        @Size(min = 1, max = 100)
        List<@NotNull @Valid InventoryReturnLine> lines,
        @NotNull
        Instant receivedAt
) {
    public InventoryReturn(ReturnId returnId, ShipmentId originalShipmentId, List<InventoryReturnLine> lines,
            Instant receivedAt) {
        this.returnId = returnId;
        this.originalShipmentId = originalShipmentId;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        this.receivedAt = receivedAt;
        DomainValidator.validate(this);
        if (receivedAt.getNano() % 1_000 != 0) {
            throw new IllegalArgumentException("Invalid inventory return time precision");
        }
        if (this.lines.stream().map(InventoryReturnLine::skuId).distinct().count() != this.lines.size()) {
            throw new IllegalArgumentException("Duplicate inventory return SKU");
        }
    }
}
