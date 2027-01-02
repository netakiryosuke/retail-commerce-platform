package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.OrderLine;
import com.netakiryosuke.ec.domain.entity.ShipmentLine;
import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentEarnRule;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
        if (!Objects.equals(order.earnedRuleVersion(), earnRuleVersion) || unitYen <= 0 || pointsPerUnit <= 0
                || productTaxLines.size() != order.lines().size()) {
            throw new IllegalArgumentException("Shipment settlement input conflicts");
        }
        List<ShipmentTaxableLine> taxableLines = new ArrayList<>();
        Map<UUID, OrderLine> sourceLines = new HashMap<>();
        Set<UUID> lineIds = new HashSet<>();
        order.lines().forEach(line -> lineIds.add(line.lineId()));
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
        Map<UUID, Long> earnedByLine = new ShipmentEarnRule(earnRuleVersion, unitYen, pointsPerUnit).allocate(eligible);
        return allocations.stream().map(allocation -> new ShipmentLine(shipmentId,
                sourceLines.get(allocation.taxableLine().lineId()), allocation,
                earnedByLine.getOrDefault(allocation.taxableLine().lineId(), 0L))).toList();
    }

    private boolean isNewId(UUID lineId) {
        return lineId.version() == 7 && lineId.variant() == 2;
    }
}
