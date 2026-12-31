package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcSkuCostRepositoryTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcSkuCostRepository skuCostRepository = new JdbcSkuCostRepository(jdbcClient);
    private final Instant effectiveFrom = Instant.parse("2027-01-01T00:00:00Z");
    private final Instant effectiveTo = effectiveFrom.plusSeconds(60);
    private final SkuCost stored = new SkuCost(UUID.randomUUID(), UUID.randomUUID(), 700,
            effectiveFrom, effectiveTo, 1, effectiveFrom);

    @Test
    @DisplayName("一括照会はSKU集合と精度を保持した出荷時刻を束縛し原価版を復元する")
    void findBySkuIdInAndEffectiveAt() throws Exception {
        // Given
        List<UUID> skuIds = List.of(stored.skuId(), UUID.randomUUID());
        Instant shipmentOccurredAt = effectiveTo.minusNanos(1);
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getObject("id", UUID.class)).thenReturn(stored.id());
        Mockito.when(resultSet.getObject("sku_id", UUID.class)).thenReturn(stored.skuId());
        Mockito.when(resultSet.getLong("unit_cost_yen")).thenReturn(stored.unitCostYen());
        Mockito.when(resultSet.getObject("effective_from", OffsetDateTime.class))
                .thenReturn(OffsetDateTime.ofInstant(effectiveFrom, ZoneOffset.UTC));
        Mockito.when(resultSet.getObject("effective_to", OffsetDateTime.class))
                .thenReturn(OffsetDateTime.ofInstant(effectiveTo, ZoneOffset.UTC));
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
        List<SkuCost> result = skuCostRepository.findBySkuIdInAndEffectiveAt(skuIds, shipmentOccurredAt);

        // Then
        Assertions.assertThat(result).containsExactly(stored);
        Mockito.verify(statement).param("skuIds", skuIds);
        Mockito.verify(statement).param("effectiveAt",
                OffsetDateTime.ofInstant(effectiveTo.minusNanos(1000), ZoneOffset.UTC));
        Mockito.verify(jdbcClient).sql(Mockito.contains("effective_from <= :effectiveAt"));
    }

    @Test
    @DisplayName("単一原価版不存在の場合は空で返す")
    void lookupMissingCost() {
        // Given
        UUID skuCostId = UUID.randomUUID();
        JdbcClient.MappedQuerySpec<SkuCost> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<SkuCost>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());

        // When
        Optional<SkuCost> result = skuCostRepository.findById(skuCostId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(statement).param("skuCostId", skuCostId);
    }
}
