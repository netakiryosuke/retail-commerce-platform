package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.entity.Shipment;
import com.netakiryosuke.ec.domain.entity.ShipmentLine;
import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record ReceiptSnapshot(
        @NotNull
        UUID orderId,
        @NotNull
        UUID shipmentId,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long shipmentVersion,
        @NotNull
        Instant transactionAt,
        @NotNull
        LocalDate transactionDate,
        @NotNull
        Instant issuedAt,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String issuerName,
        @CodePointLength(min = 1, max = 100)
        String addressee,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String templateVersion,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String fontVersion,
        @NotNull
        @Size(min = 1, max = 101)
        List<@NotNull @Valid ShipmentLine> lines
) {
    public ReceiptSnapshot(UUID orderId, UUID shipmentId, long shipmentVersion, Instant transactionAt,
            LocalDate transactionDate, Instant issuedAt, String issuerName, String addressee, String templateVersion,
            String fontVersion, List<ShipmentLine> lines) {
        this.orderId = orderId;
        this.shipmentId = shipmentId;
        this.shipmentVersion = shipmentVersion;
        this.transactionAt = transactionAt;
        this.transactionDate = transactionDate;
        this.issuedAt = issuedAt;
        this.issuerName = issuerName;
        this.addressee = addressee;
        this.templateVersion = templateVersion;
        this.fontVersion = fontVersion;
        this.lines = lines == null ? null : List.copyOf(lines);
        DomainValidator.validate(this);
        if (issuedAt.isBefore(transactionAt)) {
            throw new IllegalArgumentException("Receipt issue time precedes transaction");
        }
        validateLines();
        ShipmentLineTax.validateAllocation(this.lines.stream().map(ShipmentLine::allocation).toList());
    }

    public static ReceiptSnapshot fromShipment(Shipment shipment, Instant issuedAt, String issuerName, String addressee,
            String templateVersion, String fontVersion) {
        if (shipment.state() != ShipmentState.CONFIRMED) {
            throw new IllegalStateException("Receipt requires confirmed shipment");
        }
        return new ReceiptSnapshot(shipment.orderId(), shipment.id(), shipment.version(), shipment.shippedAt(),
                shipment.operationalDate(), issuedAt, issuerName, addressee, templateVersion, fontVersion, shipment.lines());
    }

    private void validateLines() {
        Set<UUID> lineIds = new HashSet<>();
        Set<UUID> orderLineIds = new HashSet<>();
        int shippingCount = 0;
        long grossAmount = 0;
        long earnedPoints = 0;
        for (ShipmentLine line : lines) {
            if (!shipmentId.equals(line.shipmentId()) || !lineIds.add(line.lineId())) {
                throw new IllegalArgumentException("Receipt shipment or line identity conflicts");
            }
            if (line.isShipping()) {
                shippingCount++;
            } else if (!orderId.equals(line.sourceOrderLine().orderId())
                    || !orderLineIds.add(line.sourceOrderLine().lineId())) {
                throw new IllegalArgumentException("Receipt source order conflicts");
            }
            grossAmount = Math.addExact(grossAmount, line.grossAmount());
            earnedPoints = Math.addExact(earnedPoints, line.earnedPoints());
        }
        if (orderLineIds.isEmpty() || orderLineIds.size() > 100 || shippingCount > 1
                || grossAmount > 9_007_199_254_740_991L || earnedPoints > 9_007_199_254_740_991L) {
            throw new IllegalArgumentException("Receipt lines or amounts conflict");
        }
    }

    @Override
    public String toString() {
        return "ReceiptSnapshot[redacted]";
    }
}
