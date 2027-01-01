package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.infrastructure.dao.SkuCostDao;
import com.netakiryosuke.productmaster.infrastructure.dto.SkuCostSearchRow;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class JdbcSkuCostRepositoryTest {
    private final SkuCostDao dao = Mockito.mock(SkuCostDao.class);
    private final JdbcSkuCostRepository repository =
            new JdbcSkuCostRepository(Mockito.mock(NamedParameterJdbcTemplate.class), dao);
    private final Instant from = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final SkuCost cost = new SkuCost(UUID.randomUUID(), UUID.randomUUID(), 700, from, null, 1, from);

    @Test
    @DisplayName("原価版と総件数を同一結果から復元し範囲外ページでも総件数を保つ")
    void restoresCostPage() {
        // Given
        SkuCostSearchRow row = new SkuCostSearchRow(3, cost.id(), cost.skuId(), cost.unitCostYen(),
                from.atOffset(ZoneOffset.UTC), null, cost.version(), from.atOffset(ZoneOffset.UTC));
        SkuCostSearchRow empty = new SkuCostSearchRow(3, null, null, null, null, null, null, null);
        Mockito.when(dao.selectPage(cost.skuId(), null, 1, 0)).thenReturn(List.of(row));
        Mockito.when(dao.selectPage(cost.skuId(), null, 1, 3)).thenReturn(List.of(empty));

        // When
        Page<SkuCost> result = repository.findBySkuIdAndEffectiveAt(cost.skuId(), null, PageRequest.of(0, 1));
        Page<SkuCost> outside = repository.findBySkuIdAndEffectiveAt(cost.skuId(), null, PageRequest.of(3, 1));

        // Then
        Assertions.assertThat(result.getContent()).containsExactly(cost);
        Assertions.assertThat(result.getTotalElements()).isEqualTo(3);
        Assertions.assertThat(outside.getContent()).isEmpty();
        Assertions.assertThat(outside.getTotalElements()).isEqualTo(3);
    }

    @Test
    @DisplayName("総件数欠損や任意ソートを正常な空ページとして扱わない")
    void rejectsInvalidPage() {
        // Given
        Mockito.when(dao.selectPage(null, null, 1, 0)).thenReturn(List.of());

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                repository.findBySkuIdAndEffectiveAt(null, null, PageRequest.of(0, 1)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                repository.findBySkuIdAndEffectiveAt(null, null, Pageable.unpaged()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                repository.findBySkuIdAndEffectiveAt(null, null, PageRequest.of(0, 1, Sort.by("unitCostYen"))));
        Mockito.verify(dao).selectPage(null, null, 1, 0);
        Mockito.verifyNoMoreInteractions(dao);
    }
}
