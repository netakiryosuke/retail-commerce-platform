package com.netakiryosuke.inventory.domain.service;

import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryShortage;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public final class InventoryReservationDomainService {
    public List<InventoryShortage> findShortages(List<InventoryReservationLine> reservationLines,
            List<InventoryAvailability> availabilities, Instant evaluatedAt) {
        if (reservationLines == null || reservationLines.isEmpty() || reservationLines.size() > 100) {
            throw new IllegalArgumentException("Invalid inventory reservation line count");
        }
        Set<SkuId> skuIds = new HashSet<>();
        for (InventoryReservationLine line : reservationLines) {
            if (line == null || !skuIds.add(line.skuId())) {
                throw new IllegalArgumentException("Invalid or duplicate inventory reservation line");
            }
        }

        if (availabilities == null || evaluatedAt == null || availabilities.size() != skuIds.size()) {
            throw new IllegalStateException("Incomplete inventory availability evaluation");
        }
        Map<SkuId, InventoryAvailability> availabilitiesBySkuId = new HashMap<>();
        for (InventoryAvailability availability : availabilities) {
            if (availability == null || !skuIds.contains(availability.skuId())
                    || !evaluatedAt.equals(availability.evaluatedAt())
                    || availabilitiesBySkuId.putIfAbsent(availability.skuId(), availability) != null) {
                throw new IllegalStateException("Inconsistent inventory availability evaluation");
            }
        }

        List<InventoryShortage> shortages = new ArrayList<>();
        for (InventoryReservationLine line : reservationLines) {
            InventoryAvailability availability = availabilitiesBySkuId.get(line.skuId());
            if (line.quantity() > availability.available()) {
                shortages.add(new InventoryShortage(line.skuId(), line.quantity(), availability.available()));
            }
        }
        return List.copyOf(shortages);
    }
}
