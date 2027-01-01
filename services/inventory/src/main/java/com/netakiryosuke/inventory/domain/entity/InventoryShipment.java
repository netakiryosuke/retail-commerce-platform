package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.InventoryShipmentLine;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.ShipmentId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record InventoryShipment(
        @NotNull
        @Valid
        ShipmentId shipmentId,
        @NotNull
        @Valid
        ReservationId reservationId,
        @NotNull
        @Valid
        OrderId orderId,
        @NotNull
        @Size(min = 1, max = 100)
        List<@NotNull @Valid InventoryShipmentLine> lines,
        @NotNull
        Instant shippedAt
) {
    public InventoryShipment(ShipmentId shipmentId, ReservationId reservationId, OrderId orderId,
            List<InventoryShipmentLine> lines, Instant shippedAt) {
        this.shipmentId = shipmentId;
        this.reservationId = reservationId;
        this.orderId = orderId;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        this.shippedAt = shippedAt;
        DomainValidator.validate(this);
        if (shippedAt.getNano() % 1_000 != 0) {
            throw new IllegalArgumentException("Invalid inventory shipment time precision");
        }
        if (this.lines.stream().map(InventoryShipmentLine::skuId).distinct().count() != this.lines.size()) {
            throw new IllegalArgumentException("Duplicate inventory shipment SKU");
        }
    }
}
