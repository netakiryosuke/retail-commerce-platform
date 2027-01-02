package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.OrderLine;
import com.netakiryosuke.ec.domain.entity.ShipmentLine;
import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public final class ShipmentSettlementDomainService {
    private final ShipmentTaxDomainService shipmentTaxDomainService;

    public ShipmentSettlementDomainService(ShipmentTaxDomainService shipmentTaxDomainService) {
        this.shipmentTaxDomainService = shipmentTaxDomainService;
    }

    public List<ShipmentLine> settle(UUID shipmentId, Order order, Map<UUID, ShipmentTaxableLine> productTaxLines,
            ShipmentTaxableLine shippingTaxLine, String earnRuleVersion, long unitYen, long pointsPerUnit) {
        if (!order.earnedRuleVersion().equals(earnRuleVersion) || unitYen <= 0 || pointsPerUnit <= 0
                || productTaxLines.size() != order.lines().size()) {
            throw new IllegalArgumentException("Shipment settlement input conflicts");
        }
        List<ShipmentTaxableLine> taxableLines = new ArrayList<>();
        Map<UUID, OrderLine> sourceLines = new HashMap<>();
        Set<UUID> lineIds = new HashSet<>();
        for (OrderLine orderLine : order.lines()) {
            ShipmentTaxableLine taxableLine = productTaxLines.get(orderLine.lineId());
            if (taxableLine == null || taxableLine.chargeAmount() != orderLine.chargeAmount()
                    || !lineIds.add(taxableLine.lineId()) || !isNewId(taxableLine.lineId())) {
                throw new IllegalArgumentException("Shipment taxable product line conflicts");
            }
            taxableLines.add(taxableLine);
            sourceLines.put(taxableLine.lineId(), orderLine);
        }
        if (shippingTaxLine != null) {
            if (shippingTaxLine.chargeAmount() != order.agreedShippingYen()
                    || !lineIds.add(shippingTaxLine.lineId()) || !isNewId(shippingTaxLine.lineId())) {
                throw new IllegalArgumentException("Shipment taxable shipping line conflicts");
            }
            taxableLines.add(shippingTaxLine);
        } else if (order.agreedShippingYen() != 0) {
            throw new IllegalArgumentException("Shipment shipping line is required");
        }
        List<ShipmentLineTax> allocations = shipmentTaxDomainService.allocateTaxes(taxableLines);
        List<ShipmentLineTax> eligible = allocations.stream().filter(allocation -> {
            OrderLine source = sourceLines.get(allocation.taxableLine().lineId());
            return source != null && source.pointEarnAllowed() && allocation.netAmount() > 0;
        }).toList();
        long eligibleNet = eligible.stream().mapToLong(ShipmentLineTax::netAmount).sum();
        long totalEarned = Math.multiplyExact(eligibleNet / unitYen, pointsPerUnit);
        if (totalEarned > 9_007_199_254_740_991L) {
            throw new IllegalArgumentException("Shipment earned points exceed maximum");
        }
        Map<UUID, Long> earnedByLine = allocatePoints(eligible, eligibleNet, totalEarned);
        return allocations.stream().map(allocation -> new ShipmentLine(shipmentId,
                sourceLines.get(allocation.taxableLine().lineId()), allocation,
                earnedByLine.getOrDefault(allocation.taxableLine().lineId(), 0L))).toList();
    }

    private Map<UUID, Long> allocatePoints(List<ShipmentLineTax> eligible, long eligibleNet, long totalEarned) {
        Map<UUID, Long> earnedByLine = new HashMap<>();
        if (totalEarned == 0) {
            return earnedByLine;
        }
        BigInteger denominator = BigInteger.valueOf(eligibleNet);
        Map<UUID, BigInteger> remainders = new HashMap<>();
        long assigned = 0;
        for (ShipmentLineTax allocation : eligible) {
            UUID lineId = allocation.taxableLine().lineId();
            BigInteger[] quotientRemainder = BigInteger.valueOf(allocation.netAmount())
                    .multiply(BigInteger.valueOf(totalEarned)).divideAndRemainder(denominator);
            long floor = quotientRemainder[0].longValueExact();
            earnedByLine.put(lineId, floor);
            remainders.put(lineId, quotientRemainder[1]);
            assigned = Math.addExact(assigned, floor);
        }
        List<UUID> ranked = remainders.keySet().stream()
                .sorted(Comparator.<UUID, BigInteger>comparing(remainders::get).reversed()
                        .thenComparing(UUID::toString))
                .toList();
        for (int index = 0; index < totalEarned - assigned; index++) {
            earnedByLine.compute(ranked.get(index), (lineId, floor) -> Math.incrementExact(floor));
        }
        return earnedByLine;
    }

    private boolean isNewId(UUID lineId) {
        return lineId.version() == 7 && lineId.variant() == 2;
    }
}
