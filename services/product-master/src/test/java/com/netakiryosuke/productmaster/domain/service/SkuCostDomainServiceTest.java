package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkuCostDomainServiceTest {
    private static final Instant FROM = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant SHIPPED_AT = FROM.plusSeconds(1);
    private final SkuCostDomainService skuCostDomainService = new SkuCostDomainService();
    private final UUID firstSkuId = UUID.randomUUID();
    private final UUID secondSkuId = UUID.randomUUID();

    @Test
    @DisplayName("全SKUの有効原価版が揃う場合は指定順で返す")
    void returnsAllCostsInSkuOrder() {
        // Given
        SkuCost first = cost(firstSkuId, SHIPPED_AT, null);
        SkuCost second = cost(secondSkuId, FROM, SHIPPED_AT.plusSeconds(1));
        List<UUID> targetSkuIds = List.of(firstSkuId, secondSkuId);

        // When
        List<SkuCost> result = skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, List.of(second, first));

        // Then
        Assertions.assertThat(result).containsExactly(first, second);
    }

    @Test
    @DisplayName("一件でも有効原価版が欠ける場合は部分集合を返さない")
    void rejectsIncompleteCosts() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId, secondSkuId);
        List<SkuCost> incomplete = List.of(cost(firstSkuId, FROM, null));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, incomplete)).isInstanceOf(MissingEffectiveSkuCostsException.class);
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, List.of())).isInstanceOf(MissingEffectiveSkuCostsException.class);
    }

    @Test
    @DisplayName("有効原価版の重複と他SKUの紛れ込みは欠損と区別して拒否する")
    void rejectsConflictingSkuCosts() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId, secondSkuId);
        SkuCost first = cost(firstSkuId, FROM, null);
        SkuCost overlapping = cost(firstSkuId, FROM.minusSeconds(1), null);
        SkuCost unrelated = cost(UUID.randomUUID(), FROM, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, List.of(first, overlapping)))
                .isInstanceOf(ConflictingEffectiveSkuCostsException.class);
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, List.of(first, unrelated)))
                .isInstanceOf(ConflictingEffectiveSkuCostsException.class);
    }

    @Test
    @DisplayName("原価版IDを複数SKUへ流用した場合は拒否する")
    void rejectsDuplicateCostVersionIdentity() {
        // Given
        SkuCost first = cost(firstSkuId, FROM, null);
        SkuCost second = new SkuCost(first.id(), secondSkuId, 700, FROM, null, 0, FROM);
        List<UUID> targetSkuIds = List.of(firstSkuId, secondSkuId);

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, List.of(first, second)))
                .isInstanceOf(ConflictingEffectiveSkuCostsException.class);
    }

    @Test
    @DisplayName("終了境界・将来版・null要素の混入を不整合として拒否する")
    void rejectsIneffectiveAndNullCosts() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId);
        SkuCost expired = cost(firstSkuId, FROM, SHIPPED_AT);
        SkuCost future = cost(firstSkuId, SHIPPED_AT.plusSeconds(1), null);

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, List.of(expired))).isInstanceOf(ConflictingEffectiveSkuCostsException.class);
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, List.of(future))).isInstanceOf(ConflictingEffectiveSkuCostsException.class);
        Assertions.assertThatThrownBy(() -> skuCostDomainService.resolveEffectiveCosts(
                targetSkuIds, SHIPPED_AT, Arrays.asList((SkuCost) null))).isInstanceOf(ConflictingEffectiveSkuCostsException.class);
    }

    private static SkuCost cost(UUID skuId, Instant from, Instant to) {
        return new SkuCost(UUID.randomUUID(), skuId, 700, from, to, 0, FROM);
    }
}
