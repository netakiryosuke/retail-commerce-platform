package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import com.netakiryosuke.productmaster.domain.service.ConflictingEffectiveSkuCostsException;
import com.netakiryosuke.productmaster.domain.service.MissingEffectiveSkuCostsException;
import com.netakiryosuke.productmaster.domain.service.SkuCostDomainService;
import com.netakiryosuke.productmaster.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SkuCostApplicationService {
    private static final int MAX_BATCH_SIZE = 100;
    private final SkuCostRepository skuCostRepository;
    private final SkuCostDomainService skuCostDomainService;

    public SkuCostApplicationService(SkuCostRepository skuCostRepository, SkuCostDomainService skuCostDomainService) {
        this.skuCostRepository = skuCostRepository;
        this.skuCostDomainService = skuCostDomainService;
    }

    @PreAuthorize("@coreCostMethodAuthorization.canLookup()")
    @Transactional(readOnly = true)
    public List<SkuCost> lookupEffectiveCosts(List<SkuId> skuIds, Instant shipmentOccurredAt) {
        if (skuIds == null || skuIds.isEmpty() || skuIds.size() > MAX_BATCH_SIZE
                || skuIds.stream().anyMatch(Objects::isNull) || shipmentOccurredAt == null) {
            throw new IllegalArgumentException("Invalid effective cost lookup");
        }
        List<UUID> targetSkuIds = skuIds.stream().map(SkuId::value).toList();
        if (new HashSet<>(targetSkuIds).size() != targetSkuIds.size()) {
            throw new IllegalArgumentException("Duplicate SKU reference");
        }

        List<SkuCost> effectiveCosts = skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, shipmentOccurredAt);
        try {
            return skuCostDomainService.resolveEffectiveCosts(targetSkuIds, shipmentOccurredAt, effectiveCosts);
        } catch (MissingEffectiveSkuCostsException exception) {
            throw new ProductResourceNotFoundException(exception);
        } catch (ConflictingEffectiveSkuCostsException exception) {
            throw new EffectiveSkuCostConflictException(exception);
        }
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadCost()")
    @Transactional(readOnly = true)
    public Page<SkuCost> search(SkuId skuId, Instant effectiveAt, Pageable pageable) {
        if (pageable == null || pageable.isUnpaged() || pageable.getPageSize() > 100) {
            throw new IllegalArgumentException("Invalid search page");
        }
        return skuCostRepository.findBySkuIdAndEffectiveAt(skuId == null ? null : skuId.value(), effectiveAt, pageable);
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadCost()")
    @Transactional(readOnly = true)
    public SkuCost lookup(UUID skuCostId) {
        return skuCostRepository.findById(skuCostId).orElseThrow(ProductResourceNotFoundException::new);
    }
}
