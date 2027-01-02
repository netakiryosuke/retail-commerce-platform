package com.netakiryosuke.inventory.domain.service;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class InventoryDomainService {
    public void validateSkuIds(List<SkuId> skuIds) {
        if (skuIds == null || skuIds.isEmpty() || skuIds.size() > 100) {
            throw new IllegalArgumentException("Invalid inventory SKU count");
        }
        Set<SkuId> uniqueSkuIds = new HashSet<>();
        for (SkuId skuId : skuIds) {
            if (skuId == null || !uniqueSkuIds.add(skuId)) {
                throw new IllegalArgumentException("Invalid or duplicate inventory SKU");
            }
        }
    }

    public List<InventoryAvailability> evaluateAvailabilities(List<SkuId> skuIds, List<Inventory> inventories,
            List<InventoryReservation> reservations, Instant evaluatedAt) {
        validateSkuIds(skuIds);
        Set<SkuId> targetSkuIds = Set.copyOf(skuIds);
        Map<SkuId, Inventory> inventoriesBySkuId = new HashMap<>();
        for (Inventory inventory : inventories) {
            if (inventory == null || !targetSkuIds.contains(inventory.skuId())
                    || inventoriesBySkuId.putIfAbsent(inventory.skuId(), inventory) != null) {
                throw new IllegalStateException("Inconsistent inventory balances");
            }
        }
        Set<ReservationId> reservationIds = new HashSet<>();
        for (InventoryReservation reservation : reservations) {
            if (reservation == null || !reservationIds.add(reservation.id())
                    || reservation.lines().stream().noneMatch(line -> targetSkuIds.contains(line.skuId()))
                    || reservation.lines().stream().anyMatch(line -> targetSkuIds.contains(line.skuId())
                            && !inventoriesBySkuId.containsKey(line.skuId()))) {
                throw new IllegalStateException("Inconsistent inventory reservations");
            }
        }
        return skuIds.stream().map(skuId -> {
            Inventory inventory = inventoriesBySkuId.get(skuId);
            if (inventory == null) {
                return InventoryAvailability.unregistered(skuId, evaluatedAt);
            }
            return inventory.evaluate(reservations, evaluatedAt).availability();
        }).toList();
    }
}
