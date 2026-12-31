package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 未配線候補。原価管理専用Method Security・冪等性・監査なしでは公開しない。
class SkuCostApplicationService {
    private final SkuCostRepository skuCostRepository;
    private final Clock clock;

    SkuCostApplicationService(SkuCostRepository skuCostRepository, Clock clock) {
        this.skuCostRepository = skuCostRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SkuCost lookup(UUID skuCostId) {
        return skuCostRepository.findById(skuCostId)
                .orElseThrow(() -> new IllegalArgumentException("Cost version not found"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SkuCost register(SkuCost skuCost) {
        if (skuCost.id().version() != 7 || skuCost.id().variant() != 2 || skuCost.version() != 0) {
            throw new IllegalArgumentException("Initial cost identity or version is invalid");
        }
        List<SkuCost> existingCosts = skuCostRepository.findBySkuIdForUpdate(skuCost.skuId());
        Instant now = clock.instant();
        SkuCost registered = new SkuCost(skuCost.id(), skuCost.skuId(), skuCost.unitCostYen(),
                skuCost.effectiveFrom(), skuCost.effectiveTo(), 0, now);
        Optional<SkuCost> predecessor = existingCosts.stream()
                .filter(cost -> cost.effectiveTo() == null && cost.effectiveFrom().isBefore(registered.effectiveFrom()))
                .findFirst();
        if (existingCosts.stream().filter(cost -> predecessor.isEmpty() || !cost.id().equals(predecessor.get().id()))
                .anyMatch(registered::overlaps)) {
            throw new IllegalStateException("Cost period conflict");
        }
        if (predecessor.isPresent()) {
            SkuCost previous = predecessor.get();
            SkuCost closed = previous.closeForSuccessor(registered.effectiveFrom(), now);
            skuCostRepository.update(closed, previous.version());
        }
        skuCostRepository.insert(registered);
        return registered;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SkuCost updateFuture(SkuCost skuCost, long expectedVersion) {
        List<SkuCost> existingCosts = skuCostRepository.findBySkuIdForUpdate(skuCost.skuId());
        SkuCost current = existingCosts.stream().filter(cost -> cost.id().equals(skuCost.id())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Cost version not found"));
        if (current.version() != expectedVersion) {
            throw new IllegalStateException("Cost version conflict");
        }
        SkuCost updated = current.updateFuture(skuCost.unitCostYen(), skuCost.effectiveFrom(),
                skuCost.effectiveTo(), clock.instant());
        if (existingCosts.stream().filter(cost -> !cost.id().equals(current.id())).anyMatch(updated::overlaps)) {
            throw new IllegalStateException("Cost period conflict");
        }
        skuCostRepository.update(updated, current.version());
        return updated;
    }
}
