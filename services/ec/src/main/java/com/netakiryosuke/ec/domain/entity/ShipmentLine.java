package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record ShipmentLine(
        @NotNull
        UUID shipmentId,
        @Valid
        OrderLine sourceOrderLine,
        @NotNull
        @Valid
        ShipmentLineTax allocation,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long earnedPoints
) {
    public ShipmentLine(UUID shipmentId, OrderLine sourceOrderLine, ShipmentLineTax allocation, long earnedPoints) {
        this.shipmentId = shipmentId;
        this.sourceOrderLine = sourceOrderLine;
        this.allocation = allocation;
        this.earnedPoints = earnedPoints;
        DomainValidator.validate(this);
        if (sourceOrderLine == null) {
            if (earnedPoints != 0) {
                throw new IllegalArgumentException("Shipping cannot earn points");
            }
        } else if (sourceOrderLine.chargeAmount() != chargeAmount()
                || (!sourceOrderLine.pointEarnAllowed() && earnedPoints != 0)
                || (netAmount() == 0 && earnedPoints != 0)) {
            throw new IllegalArgumentException("Shipment line conflicts with agreed order line");
        }
    }

    public UUID lineId() {
        return allocation.taxableLine().lineId();
    }

    public long grossAmount() {
        return sourceOrderLine == null ? chargeAmount() : sourceOrderLine.grossAmount();
    }

    public long chargeAmount() {
        return allocation.taxableLine().chargeAmount();
    }

    public long discountAmount() {
        return sourceOrderLine == null ? 0 : sourceOrderLine.allocatedDiscount();
    }

    public long taxAmount() {
        return allocation.taxAmount();
    }

    public long netAmount() {
        return allocation.netAmount();
    }

    public long quantity() {
        return sourceOrderLine == null ? 1 : sourceOrderLine.quantity();
    }

    public boolean isShipping() {
        return sourceOrderLine == null;
    }
}
