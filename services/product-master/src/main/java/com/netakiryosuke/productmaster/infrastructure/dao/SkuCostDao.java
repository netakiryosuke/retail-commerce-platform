package com.netakiryosuke.productmaster.infrastructure.dao;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.infrastructure.dto.SkuCostSearchRow;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SkuCostDao {
    private final JdbcClient jdbcClient;

    public SkuCostDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<SkuCost> selectEffectiveBySkuIds(List<UUID> skuIds, Instant shipmentOccurredAt) {
        if (skuIds.isEmpty()) {
            return List.of();
        }
        OffsetDateTime effectiveAt = OffsetDateTime.ofInstant(
                shipmentOccurredAt.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
        return jdbcClient.sql("""
                SELECT id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at
                FROM product_master.sku_costs
                WHERE sku_id IN (:skuIds)
                    AND effective_from <= :effectiveAt
                    AND (effective_to IS NULL OR :effectiveAt < effective_to)
                ORDER BY sku_id, effective_from, id
                """)
                .param("skuIds", skuIds)
                .param("effectiveAt", effectiveAt)
                .query(SkuCostDao::mapCost)
                .list();
    }

    public List<SkuCostSearchRow> selectPage(UUID skuId, Instant effectiveAt, int limit, long offset) {
        OffsetDateTime timestamp = effectiveAt == null ? null
                : OffsetDateTime.ofInstant(effectiveAt.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
        return jdbcClient.sql("""
                WITH matching AS (
                    SELECT
                        id,
                        sku_id,
                        unit_cost_yen,
                        effective_from,
                        effective_to,
                        version,
                        updated_at
                    FROM product_master.sku_costs
                    WHERE (CAST(:skuId AS uuid) IS NULL OR sku_id = CAST(:skuId AS uuid))
                        AND (CAST(:effectiveAt AS timestamptz) IS NULL
                            OR (effective_from <= CAST(:effectiveAt AS timestamptz)
                                AND (effective_to IS NULL OR effective_to > CAST(:effectiveAt AS timestamptz))))
                ), totals AS (
                    SELECT COUNT(*) AS total_elements
                    FROM matching
                ), page_rows AS (
                    SELECT
                        id,
                        sku_id,
                        unit_cost_yen,
                        effective_from,
                        effective_to,
                        version,
                        updated_at
                    FROM matching
                    ORDER BY sku_id, effective_from, id
                    LIMIT :limit OFFSET :offset
                )
                SELECT
                    totals.total_elements,
                    page_rows.id,
                    page_rows.sku_id,
                    page_rows.unit_cost_yen,
                    page_rows.effective_from,
                    page_rows.effective_to,
                    page_rows.version,
                    page_rows.updated_at
                FROM totals
                LEFT JOIN page_rows ON TRUE
                ORDER BY page_rows.sku_id, page_rows.effective_from, page_rows.id
                """)
                .param("skuId", skuId)
                .param("effectiveAt", timestamp)
                .param("limit", limit)
                .param("offset", offset)
                .query(SkuCostSearchRow.class)
                .list();
    }

    public static SkuCost mapCost(ResultSet resultSet, int rowNumber) throws SQLException {
        UUID skuCostId = resultSet.getObject("id", UUID.class);
        UUID skuId = resultSet.getObject("sku_id", UUID.class);
        long unitCostYen = resultSet.getLong("unit_cost_yen");
        Instant effectiveFrom = resultSet.getObject("effective_from", OffsetDateTime.class).toInstant();
        OffsetDateTime storedEffectiveTo = resultSet.getObject("effective_to", OffsetDateTime.class);
        Instant effectiveTo = storedEffectiveTo == null ? null : storedEffectiveTo.toInstant();
        long version = resultSet.getLong("version");
        Instant updatedAt = resultSet.getObject("updated_at", OffsetDateTime.class).toInstant();
        try {
            return new SkuCost(skuCostId, skuId, unitCostYen, effectiveFrom, effectiveTo, version, updatedAt);
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored cost version is invalid", exception);
        }
    }
}
