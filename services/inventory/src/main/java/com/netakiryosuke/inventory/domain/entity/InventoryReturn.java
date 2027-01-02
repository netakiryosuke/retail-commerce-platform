package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReturnLine;
import com.netakiryosuke.inventory.domain.valueobject.ReturnId;
import com.netakiryosuke.inventory.domain.valueobject.ShipmentId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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

    /**
     * 元出荷と、その元出荷に対する確定済み全返品履歴を照合する。
     * 呼出元は同じトランザクションで元出荷と対象在庫を排他し、
     * 返品IDの全体一意性を確保する必要がある。
     */
    public void validateReceivableAgainst(InventoryShipment shipment, List<InventoryReturn> previousReturns) {
        Objects.requireNonNull(shipment);
        Objects.requireNonNull(previousReturns);
        if (!originalShipmentId.equals(shipment.shipmentId())) {
            throw new IllegalArgumentException("Inventory return original shipment mismatch");
        }

        Map<SkuId, Long> remainingQuantities = new HashMap<>();
        shipment.lines().forEach(line -> remainingQuantities.put(line.skuId(), line.quantity()));
        Set<ReturnId> returnIds = new HashSet<>();
        returnIds.add(returnId);

        for (InventoryReturn previousReturn : previousReturns) {
            if (previousReturn == null || !originalShipmentId.equals(previousReturn.originalShipmentId())
                    || !returnIds.add(previousReturn.returnId())) {
                throw new IllegalArgumentException("Invalid or duplicate inventory return history");
            }
            subtractFromRemaining(previousReturn.lines(), remainingQuantities);
        }
        subtractFromRemaining(lines, remainingQuantities);
    }

    private static void subtractFromRemaining(List<InventoryReturnLine> lines, Map<SkuId, Long> remainingQuantities) {
        for (InventoryReturnLine line : lines) {
            Long remaining = remainingQuantities.get(line.skuId());
            if (remaining == null || line.quantity() > remaining) {
                throw new IllegalArgumentException("Inventory return quantity exceeds original shipment");
            }
            remainingQuantities.put(line.skuId(), remaining - line.quantity());
        }
    }
}
