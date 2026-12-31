package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import com.netakiryosuke.productmaster.domain.valueobject.SkuCostId;
import com.netakiryosuke.productmaster.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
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
    private final SkuCostApplicationService skuCostApplicationService = new SkuCostApplicationService(skuCostRepository);

    @Test
    @DisplayName("単一原価版を不変IDで取得する")
    void lookupCostVersion() {
        // Given
        SkuCost cost = cost(firstSkuId, FROM, null);
        Mockito.when(skuCostRepository.findById(cost.id())).thenReturn(Optional.of(cost));

        // When
        SkuCost result = skuCostApplicationService.lookup(new SkuCostId(cost.id()));

        // Then
        Assertions.assertThat(result).isEqualTo(cost);
        Mockito.verify(skuCostRepository).findById(cost.id());
        Mockito.verifyNoMoreInteractions(skuCostRepository);
    }

    @Test
    @DisplayName("不存在の単一原価版は固定の例外で失敗する")
    void missingCostVersion() {
        // Given
        UUID missingCostId = UUID.randomUUID();
        Mockito.when(skuCostRepository.findById(missingCostId)).thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookup(new SkuCostId(missingCostId)))
                .isInstanceOf(ProductResourceNotFoundException.class)
                .hasMessage("Product resource not found");
    }

    @Test
    @DisplayName("全SKUの出荷時点の版が揃う場合は一括取得して要求順に返す")
    void lookupAllEffectiveCosts() {
        // Given
        List<UUID> requested = List.of(firstSkuId, secondSkuId);
        SkuCost first = cost(firstSkuId, FROM, null);
        SkuCost second = cost(secondSkuId, FROM, SHIPPED_AT.plusSeconds(1));
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT))
                .thenReturn(List.of(second, first));

        // When
        List<SkuCost> result = skuCostApplicationService.lookupEffectiveCosts(requested.stream().map(SkuId::new).toList(), SHIPPED_AT);

        // Then
        Assertions.assertThat(result).containsExactly(first, second);
        Mockito.verify(skuCostRepository).findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT);
        Mockito.verifyNoMoreInteractions(skuCostRepository);
    }

    @Test
    @DisplayName("一部SKUの原価が欠損すれば補完や部分返却を行わない")
    void missingEffectiveCost() {
        // Given
        List<UUID> requested = List.of(firstSkuId, secondSkuId);
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT))
                .thenReturn(List.of(cost(firstSkuId, FROM, null)));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(requested.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(ProductResourceNotFoundException.class);
        Mockito.verify(skuCostRepository).findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT);
        Mockito.verifyNoMoreInteractions(skuCostRepository);
    }

    @Test
    @DisplayName("一SKUに有効版が複数あれば不整合として拒否する")
    void overlappingEffectiveCosts() {
        // Given
        List<UUID> requested = List.of(firstSkuId);
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT))
                .thenReturn(List.of(cost(firstSkuId, FROM, null),
                        cost(firstSkuId, FROM.minusSeconds(1), null)));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(requested.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(EffectiveSkuCostConflictException.class)
                .hasMessage("Effective cost versions are inconsistent");
    }

    @Test
    @DisplayName("対象外SKUや終了境界の原価版を取得した場合も不整合として拒否する")
    void refusesUnexpectedCostVersion() {
        // Given
        List<UUID> requested = List.of(firstSkuId);
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT))
                .thenReturn(List.of(cost(secondSkuId, FROM, null)),
                        List.of(cost(firstSkuId, FROM, SHIPPED_AT)));

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(requested.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(EffectiveSkuCostConflictException.class);
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(requested.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isInstanceOf(EffectiveSkuCostConflictException.class);
    }

    @Test
    @DisplayName("一括照会は最大100件まで許容する")
    void acceptsMaximumBatchSize() {
        // Given
        List<UUID> requested = IntStream.range(0, 100).mapToObj(index -> UUID.randomUUID()).toList();
        List<SkuCost> costs = requested.stream().map(skuId -> cost(skuId, FROM, null)).toList();
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT)).thenReturn(costs);

        // When
        List<SkuCost> result = skuCostApplicationService.lookupEffectiveCosts(requested.stream().map(SkuId::new).toList(), SHIPPED_AT);

        // Then
        Assertions.assertThat(result).containsExactlyElementsOf(costs);
    }

    @Test
    @DisplayName("空・重複・null・101件の参照および出荷時刻なしはDB照会前に拒否する")
    void invalidLookupInput() {
        // Given
        List<UUID> excessive = IntStream.range(0, 101).mapToObj(index -> UUID.randomUUID()).toList();

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookup(null))
                .isInstanceOf(IllegalArgumentException.class);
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
        List<UUID> requested = List.of(firstSkuId);
        IllegalStateException failure = new IllegalStateException("Stored cost version is invalid");
        Mockito.when(skuCostRepository.findBySkuIdInAndEffectiveAt(requested, SHIPPED_AT)).thenThrow(failure);

        // When・Then
        Assertions.assertThatThrownBy(() -> skuCostApplicationService.lookupEffectiveCosts(requested.stream().map(SkuId::new).toList(), SHIPPED_AT))
                .isSameAs(failure);
    }

    private static SkuCost cost(UUID skuId, Instant from, Instant to) {
        return new SkuCost(UUID.randomUUID(), skuId, 700, from, to, 0, FROM);
    }
}
