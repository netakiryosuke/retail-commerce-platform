package com.netakiryosuke.inventory.application.service;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.repository.InventoryRepository;
import com.netakiryosuke.inventory.domain.repository.InventoryReservationRepository;
import com.netakiryosuke.inventory.domain.service.InventoryDomainService;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryApplicationService {
    private final InventoryRepository inventoryRepository;
    private final InventoryReservationRepository inventoryReservationRepository;
    private final InventoryDomainService inventoryDomainService;
    private final Clock clock;

    public InventoryApplicationService(InventoryRepository inventoryRepository,
            InventoryReservationRepository inventoryReservationRepository,
            InventoryDomainService inventoryDomainService, Clock clock) {
        this.inventoryRepository = inventoryRepository;
        this.inventoryReservationRepository = inventoryReservationRepository;
        this.inventoryDomainService = inventoryDomainService;
        this.clock = clock;
    }

    @PreAuthorize("""
            isAuthenticated() and hasAuthority('SCOPE_ec.inventory.read') \
            and authentication instanceof T(com.netakiryosuke.inventory.configuration.InventoryM2mAuthentication)""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<InventoryAvailability> searchAvailabilities(List<SkuId> skuIds) {
        inventoryDomainService.validateSkuIds(skuIds);
        List<SkuId> targetSkuIds = List.copyOf(skuIds);
        List<Inventory> inventories = inventoryRepository.findByIds(targetSkuIds);
        List<InventoryReservation> reservations = inventoryReservationRepository.findBySkuIds(targetSkuIds);
        Instant evaluatedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return inventoryDomainService.evaluateAvailabilities(targetSkuIds, inventories, reservations, evaluatedAt);
    }
}
