package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import com.netakiryosuke.productmaster.domain.service.SkuCostDomainService;
import com.netakiryosuke.productmaster.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class SkuCostApplicationServiceTest {
    private static final Instant FROM = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant SHIPPED_AT = FROM.plusSeconds(1);
    private final UUID firstSkuId = UUID.randomUUID();
    private final UUID secondSkuId = UUID.randomUUID();
    private final SkuCostRepository skuCostRepository = Mockito.mock(SkuCostRepository.class);
    private final SkuCostApplicationService skuCostApplicationService = new SkuCostApplicationService(skuCostRepository,
            new SkuCostDomainService());

    @Test
    @DisplayName("全SKUの出荷時点の版が揃う場合は一括取得して指定順に返す")
    void lookupAllEffectiveCosts() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId, secondSkuId);
        SkuCost first = cost(firstSkuId, FROM, null);
        SkuCost second = cost(secondSkuId, FROM, SHIPPED_AT.plusSeconds(1));
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT))
                .thenReturn(List.of(second, first));

        // When
        List<SkuCost> result = skuCostApplicationService.lookupEffectiveCosts(targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT);

        // Then
        Assertions.assertThat(result).containsExactly(first, second);
        Mockito.verify(skuCostRepository).findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT);
        Mockito.verifyNoMoreInteractions(skuCostRepository);
    }

    @Test
    @DisplayName("一部SKUの原価が欠損すれば補完や部分返却を行わない")
    void missingEffectiveCost() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId, secondSkuId);
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT))
                .thenReturn(List.of(cost(firstSkuId, FROM, null)));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(ProductResourceNotFoundException.class);
        Mockito.verify(skuCostRepository).findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT);
        Mockito.verifyNoMoreInteractions(skuCostRepository);
    }

    @Test
    @DisplayName("一SKUに有効版が複数あれば不整合として拒否する")
    void overlappingEffectiveCosts() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId);
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT))
                .thenReturn(List.of(cost(firstSkuId, FROM, null),
                        cost(firstSkuId, FROM.minusSeconds(1), null)));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(EffectiveSkuCostConflictException.class)
                .hasMessage("Effective cost versions are inconsistent");
    }

    @Test
    @DisplayName("対象外SKUや終了境界の原価版を取得した場合も不整合として拒否する")
    void refusesUnexpectedCostVersion() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId);
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT))
                .thenReturn(List.of(cost(secondSkuId, FROM, null)),
                        List.of(cost(firstSkuId, FROM, SHIPPED_AT)));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(EffectiveSkuCostConflictException.class);
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(EffectiveSkuCostConflictException.class);
    }

    @Test
    @DisplayName("異なるSKUに同じ原価版IDが返れば不整合として拒否する")
    void duplicateCostVersionId() {
        // Given
        SkuCost first = cost(firstSkuId, FROM, null);
        SkuCost second = new SkuCost(first.id(), secondSkuId, 0, FROM, null, 0, FROM);
        List<UUID> targetSkuIds = List.of(firstSkuId, secondSkuId);
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT))
                .thenReturn(List.of(first, second));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(
                targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(EffectiveSkuCostConflictException.class);
    }

    @Test
    @DisplayName("一括照会は最大100件まで許容する")
    void acceptsMaximumBatchSize() {
        // Given
        List<UUID> targetSkuIds = IntStream.range(0, 100).mapToObj(index -> UUID.randomUUID()).toList();
        List<SkuCost> costs = targetSkuIds.stream().map(skuId -> cost(skuId, FROM, null)).toList();
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT)).thenReturn(costs);

        // When
        List<SkuCost> result = skuCostApplicationService.lookupEffectiveCosts(targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT);

        // Then
        Assertions.assertThat(result).containsExactlyElementsOf(costs);
    }

    @Test
    @DisplayName("空・重複・null・101件の参照および出荷時刻なしはDB照会前に拒否する")
    void invalidLookupInput() {
        // Given
        List<UUID> excessive = IntStream.range(0, 101).mapToObj(index -> UUID.randomUUID()).toList();

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(null, SHIPPED_AT))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(List.of(), SHIPPED_AT))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(
                List.of(new SkuId(firstSkuId), new SkuId(firstSkuId)), SHIPPED_AT)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(
                Arrays.asList(new SkuId(firstSkuId), null), SHIPPED_AT)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(excessive.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(List.of(new SkuId(firstSkuId)), null))
                .isInstanceOf(IllegalArgumentException.class);
        Mockito.verifyNoInteractions(skuCostRepository);
    }

    @Test
    @DisplayName("永続化障害を原価欠損や競合に変換しない")
    void preservesRepositoryFailure() {
        // Given
        List<UUID> targetSkuIds = List.of(firstSkuId);
        IllegalStateException failure = new IllegalStateException("Stored cost version is invalid");
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(targetSkuIds, SHIPPED_AT)).thenThrow(failure);

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(targetSkuIds.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isSameAs(failure);
    }

    private static SkuCost cost(UUID skuId, Instant from, Instant to) {
        return new SkuCost(UUID.randomUUID(), skuId, 700, from, to, 0, FROM);
    }
}
