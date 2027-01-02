package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import com.netakiryosuke.ec.domain.valueobject.ShipmentState;
import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentEarnRule;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record Shipment(
        @NotNull
        UUID id,
        @NotNull
        UUID orderId,
        @NotNull
        ShipmentState state,
        UUID captureId,
        UUID inventoryShipmentId,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String operatedBy,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String earnRuleVersion,
        Instant shippedAt,
        LocalDate operationalDate,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version,
        @NotNull
        @Size(max = 101)
        List<@NotNull @Valid ShipmentLine> lines
) {
    public Shipment(UUID id, UUID orderId, ShipmentState state, UUID captureId, UUID inventoryShipmentId,
            String operatedBy, String earnRuleVersion, Instant shippedAt, LocalDate operationalDate, long version,
            List<ShipmentLine> lines) {
        this.id = id;
        this.orderId = orderId;
        this.state = state;
        this.captureId = captureId;
        this.inventoryShipmentId = inventoryShipmentId;
        this.operatedBy = operatedBy;
        this.earnRuleVersion = earnRuleVersion;
        this.shippedAt = shippedAt;
        this.operationalDate = operationalDate;
        this.version = version;
        this.lines = lines == null ? null : List.copyOf(lines);
        DomainValidator.validate(this);
        boolean confirmed = state == ShipmentState.CONFIRMED;
        if (confirmed != (shippedAt != null) || confirmed != (operationalDate != null)
                || confirmed != (inventoryShipmentId != null) || confirmed != !this.lines.isEmpty()
                || (state == ShipmentState.CAPTURED && captureId == null)
                || (state == ShipmentState.PENDING && captureId != null)) {
            throw new IllegalArgumentException("Shipment state and results conflict");
        }
        validateLines();
        validateTaxAllocation();
    }

    public static Shipment start(UUID id, Order order, String operatedBy) {
        if (id == null || id.version() != 7 || id.variant() != 2 || order.state() != OrderStatus.SHIPPING_PENDING) {
            throw new IllegalArgumentException("Shipment requires a new identifier and shipping order");
        }
        return new Shipment(id, order.id(), ShipmentState.PENDING, null, null, operatedBy,
                order.earnedRuleVersion(), null, null, 0, List.of());
    }

    public Shipment markCaptured(Order order, UUID captureId, long capturedAmount, long expectedVersion) {
        requirePendingOrder(order, expectedVersion);
        if (state != ShipmentState.PENDING || captureId == null || capturedAmount <= 0
                || capturedAmount != order.agreedChargeYen()) {
            throw new IllegalStateException("Capture result conflicts with shipment");
        }
        return new Shipment(id, orderId, ShipmentState.CAPTURED, captureId, null, operatedBy,
                earnRuleVersion, null, null, Math.incrementExact(version), List.of());
    }

    public Shipment markPaymentAttention(long expectedVersion) {
        if ((state != ShipmentState.PENDING && state != ShipmentState.CAPTURED) || version != expectedVersion) {
            throw new IllegalStateException("Shipment state or version conflicts");
        }
        return new Shipment(id, orderId, ShipmentState.PAYMENT_ATTENTION, captureId, null,
                operatedBy, earnRuleVersion, null, null, Math.incrementExact(version), List.of());
    }

    public Shipment confirm(Order order, UUID inventoryShipmentId, Instant shippedAt, LocalDate operationalDate,
            List<ShipmentLine> confirmedLines, ShipmentEarnRule earnRule, long expectedVersion) {
        requirePendingOrder(order, expectedVersion);
        if ((order.agreedChargeYen() == 0 ? state != ShipmentState.PENDING : state != ShipmentState.CAPTURED)
                || shippedAt == null || shippedAt.isBefore(order.acceptedAt())) {
            throw new IllegalStateException("Shipment payment or confirmation time conflicts");
        }
        Shipment confirmed = new Shipment(id, orderId, ShipmentState.CONFIRMED, captureId, inventoryShipmentId,
                operatedBy, earnRuleVersion, shippedAt, operationalDate, Math.incrementExact(version), confirmedLines);
        confirmed.validateOrder(order);
        confirmed.validateEarnedPoints(earnRule);
        return confirmed;
    }

    public long productGrossAmount() {
        return lines.stream().filter(line -> !line.isShipping()).mapToLong(ShipmentLine::grossAmount).sum();
    }

    public long shippingAmount() {
        return lines.stream().filter(ShipmentLine::isShipping).mapToLong(ShipmentLine::chargeAmount).sum();
    }

    public long discountAmount() {
        return lines.stream().mapToLong(ShipmentLine::discountAmount).sum();
    }

    public long chargeAmount() {
        return lines.stream().mapToLong(ShipmentLine::chargeAmount).sum();
    }

    public long taxAmount() {
        return lines.stream().mapToLong(ShipmentLine::taxAmount).sum();
    }

    public long netAmount() {
        return lines.stream().mapToLong(ShipmentLine::netAmount).sum();
    }

    public long earnedPoints() {
        return lines.stream().mapToLong(ShipmentLine::earnedPoints).sum();
    }

    private void requirePendingOrder(Order order, long expectedVersion) {
        if (!orderId.equals(order.id()) || order.state() != OrderStatus.SHIPPING_PENDING
                || version != expectedVersion || !Objects.equals(earnRuleVersion, order.earnedRuleVersion())) {
            throw new IllegalStateException("Shipment order or version conflicts");
        }
    }

    private void validateOrder(Order order) {
        Set<OrderLine> sources = new HashSet<>();
        Set<UUID> orderLineIds = new HashSet<>();
        order.lines().forEach(line -> orderLineIds.add(line.lineId()));
        for (ShipmentLine line : lines) {
            if (line.lineId().version() != 7 || line.lineId().variant() != 2
                    || orderLineIds.contains(line.lineId())) {
                throw new IllegalArgumentException("New shipment line identifier conflicts with source order");
            }
            if (!line.isShipping()) {
                sources.add(line.sourceOrderLine());
            }
        }
        if (!sources.equals(new HashSet<>(order.lines())) || productGrossAmount() != order.agreedGrossYen()
                || shippingAmount() != order.agreedShippingYen() || discountAmount() != order.agreedDiscountYen()
                || chargeAmount() != order.agreedChargeYen()) {
            throw new IllegalArgumentException("Shipment changes agreed order");
        }
    }

    private void validateLines() {
        Set<UUID> lineIds = new HashSet<>();
        Set<UUID> sources = new HashSet<>();
        int shippingCount = 0;
        long totalGross = 0;
        long totalEarned = 0;
        for (ShipmentLine line : lines) {
            if (!id.equals(line.shipmentId()) || !lineIds.add(line.lineId())) {
                throw new IllegalArgumentException("Shipment line ownership or identity conflicts");
            }
            if (line.isShipping()) {
                shippingCount++;
            } else if (!orderId.equals(line.sourceOrderLine().orderId())
                    || !sources.add(line.sourceOrderLine().lineId())) {
                throw new IllegalArgumentException("Shipment source order conflicts");
            }
            totalGross = Math.addExact(totalGross, line.grossAmount());
            totalEarned = Math.addExact(totalEarned, line.earnedPoints());
        }
        if ((!lines.isEmpty() && sources.isEmpty()) || sources.size() > 100 || shippingCount > 1
                || totalGross > 9_007_199_254_740_991L || totalEarned > 9_007_199_254_740_991L
                || (state == ShipmentState.CONFIRMED && ((captureId == null) != (chargeAmount() == 0)))) {
            throw new IllegalArgumentException("Shipment lines or amounts conflict");
        }
    }

    private void validateEarnedPoints(ShipmentEarnRule earnRule) {
        if (!Objects.equals(earnRuleVersion, earnRule.version())) {
            throw new IllegalArgumentException("Shipment earning rule conflicts");
        }
        List<ShipmentLineTax> eligible = lines.stream()
                .filter(line -> !line.isShipping() && line.sourceOrderLine().pointEarnAllowed() && line.netAmount() > 0)
                .map(ShipmentLine::allocation).toList();
        Map<UUID, Long> expected = earnRule.allocate(eligible);
        for (ShipmentLine line : lines) {
            if (line.earnedPoints() != expected.getOrDefault(line.lineId(), 0L)) {
                throw new IllegalArgumentException("Shipment earned points allocation conflicts");
            }
        }
    }

    private void validateTaxAllocation() {
        Map<Integer, List<ShipmentLineTax>> rates = lines.stream().map(ShipmentLine::allocation)
                .collect(Collectors.groupingBy(allocation -> allocation.taxableLine().taxRateBps()));
        for (List<ShipmentLineTax> rateLines : rates.values()) {
            long remainders = rateLines.stream().mapToLong(allocation ->
                    allocation.taxableLine().fractionalTaxNumerator()).sum();
            long remainingYen = remainders / rateLines.getFirst().taxableLine().taxDenominator();
            List<ShipmentLineTax> ranked = rateLines.stream().sorted(Comparator
                    .<ShipmentLineTax>comparingLong(allocation -> allocation.taxableLine().fractionalTaxNumerator())
                    .reversed().thenComparing(allocation -> allocation.taxableLine().lineId().toString())).toList();
            for (int index = 0; index < ranked.size(); index++) {
                ShipmentLineTax allocation = ranked.get(index);
                long expectedTax = allocation.taxableLine().wholeYenTax() + (index < remainingYen ? 1 : 0);
                if (allocation.taxAmount() != expectedTax) {
                    throw new IllegalArgumentException("Shipment tax allocation conflicts");
                }
            }
        }
    }

    @Override
    public String toString() {
        return "Shipment[redacted]";
    }
}
