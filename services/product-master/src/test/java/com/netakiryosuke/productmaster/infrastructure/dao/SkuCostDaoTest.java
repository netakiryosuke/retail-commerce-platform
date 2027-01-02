package com.netakiryosuke.productmaster.infrastructure.dao;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.infrastructure.dto.SkuCostSearchRow;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class SkuCostDaoTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final SkuCostDao skuCostDao = new SkuCostDao(jdbcClient);
    private final Instant from = Instant.parse("2027-01-01T00:00:00Z");
    private final Instant to = from.plusSeconds(60);
    private final SkuCost stored = new SkuCost(UUID.randomUUID(), UUID.randomUUID(), 700, from, to, 1, from);

    @Test
    @DisplayName("SKU集合を束縛し、端点直前の時刻を切り上げず原価版を復元する")
    void selectEffective() throws Exception {
        // Given
        List<UUID> skuIds = List.of(stored.skuId(), UUID.randomUUID());
        Instant shipmentOccurredAt = to.minusNanos(1);
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getObject("id", UUID.class)).thenReturn(stored.id());
        Mockito.when(resultSet.getObject("sku_id", UUID.class)).thenReturn(stored.skuId());
        Mockito.when(resultSet.getLong("unit_cost_yen")).thenReturn(stored.unitCostYen());
        Mockito.when(resultSet.getObject("effective_from", OffsetDateTime.class))
                .thenReturn(OffsetDateTime.ofInstant(from, ZoneOffset.UTC));
        Mockito.when(resultSet.getObject("effective_to", OffsetDateTime.class))
                .thenReturn(OffsetDateTime.ofInstant(to, ZoneOffset.UTC));
        Mockito.when(resultSet.getLong("version")).thenReturn(stored.version());
        Mockito.when(resultSet.getObject("updated_at", OffsetDateTime.class))
                .thenReturn(OffsetDateTime.ofInstant(stored.updatedAt(), ZoneOffset.UTC));
        JdbcClient.MappedQuerySpec<SkuCost> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<SkuCost>>any())).thenAnswer(invocation -> {
            RowMapper<SkuCost> mapper = invocation.getArgument(0);
            SkuCost mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(query.list()).thenReturn(List.of(mapped));
            return query;
        });

        // When
        List<SkuCost> result = skuCostDao.selectEffectiveBySkuIds(skuIds, shipmentOccurredAt);

        // Then
        Assertions.assertThat(result).containsExactly(stored);
        Mockito.verify(statement).param("skuIds", skuIds);
        Mockito.verify(statement).param("effectiveAt", OffsetDateTime.ofInstant(to.minusNanos(1000), ZoneOffset.UTC));
        Mockito.verify(jdbcClient).sql(Mockito.contains("sku_id IN (:skuIds)"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("effective_from <= :effectiveAt"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("effective_to IS NULL OR :effectiveAt < effective_to"));
    }

    @Test
    @DisplayName("通常原価版検索は任意条件とページ境界を束縛し時刻を切り上げない")
    void selectsCostPage() {
        // Given
        JdbcClient.MappedQuerySpec<SkuCostSearchRow> query = Mockito.mock();
        SkuCostSearchRow row = new SkuCostSearchRow(2, stored.id(), stored.skuId(), stored.unitCostYen(),
                from.atOffset(ZoneOffset.UTC), to.atOffset(ZoneOffset.UTC), stored.version(),
                stored.updatedAt().atOffset(ZoneOffset.UTC));
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(SkuCostSearchRow.class)).thenReturn(query);
        Mockito.when(query.list()).thenReturn(List.of(row));

        // When
        List<SkuCostSearchRow> result = skuCostDao.selectPage(null, to.minusNanos(1), 1, 1);

        // Then
        Assertions.assertThat(result).containsExactly(row);
        Assertions.assertThat(row.toString()).isEqualTo("SkuCostSearchRow[redacted]");
        Mockito.verify(statement).param("skuId", null);
        Mockito.verify(statement).param("effectiveAt", to.minusNanos(1000).atOffset(ZoneOffset.UTC));
        Mockito.verify(statement).param("limit", 1);
        Mockito.verify(statement).param("offset", 1L);
        Mockito.verify(jdbcClient).sql(Mockito.contains("LEFT JOIN page_rows ON TRUE"));
    }

    @Test
    @DisplayName("空のSKU集合はSQLを実行せず空の候補を返す")
    void emptySelection() {
        // Given
        // When
        List<SkuCost> result = skuCostDao.selectEffectiveBySkuIds(List.of(), from);
        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verifyNoInteractions(jdbcClient);
    }
}
