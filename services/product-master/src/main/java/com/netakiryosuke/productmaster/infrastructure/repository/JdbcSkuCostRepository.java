package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcSkuCostRepository implements SkuCostRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcSkuCostRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<SkuCost> findById(UUID skuCostId) {
        List<SkuCost> costs = jdbcTemplate.query("""
                SELECT id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at
                FROM product_master.sku_costs
                WHERE id = :skuCostId
                """, Map.of("skuCostId", skuCostId), JdbcSkuCostRepository::mapCost);
        return costs.stream().findFirst();
    }

    @Override
    public List<SkuCost> findBySkuIdForUpdate(UUID skuId) {
        requireReadCommittedTransaction();
        List<UUID> lockedIds = jdbcTemplate.queryForList("""
                SELECT id FROM product_master.skus WHERE id = :skuId FOR UPDATE
                """, Map.of("skuId", skuId), UUID.class);
        if (lockedIds.isEmpty()) {
            throw new IllegalArgumentException("SKU not found");
        }
        // READ COMMITTEDの別文で、競合TXのコミット結果を取り込んでから比較する。
        return jdbcTemplate.query("""
                SELECT id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at
                FROM product_master.sku_costs
                WHERE sku_id = :skuId
                ORDER BY effective_from, id
                """, Map.of("skuId", skuId), JdbcSkuCostRepository::mapCost);
    }

    @Override
    public void insert(SkuCost skuCost) {
        List<SkuCost> existingCosts = findBySkuIdForUpdate(skuCost.skuId());
        if (skuCost.version() != 0 || existingCosts.stream().anyMatch(skuCost::overlaps)) {
            throw new IllegalStateException("Cost version or period conflict");
        }
        jdbcTemplate.update("""
                INSERT INTO product_master.sku_costs
                    (id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at)
                VALUES (:skuCostId, :skuId, :unitCostYen, :effectiveFrom, :effectiveTo, :version, :updatedAt)
                """, costParameters(skuCost));
    }

    @Override
    public void update(SkuCost skuCost, long expectedVersion) {
        List<SkuCost> existingCosts = findBySkuIdForUpdate(skuCost.skuId());
        SkuCost existing = existingCosts.stream().filter(cost -> cost.id().equals(skuCost.id())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Cost version not found"));
        if (existing.version() != expectedVersion || skuCost.version() != Math.incrementExact(expectedVersion)
                || existingCosts.stream().filter(cost -> !cost.id().equals(skuCost.id())).anyMatch(skuCost::overlaps)) {
            throw new IllegalStateException("Cost version or period conflict");
        }
        int updatedRows = jdbcTemplate.update("""
                UPDATE product_master.sku_costs
                SET unit_cost_yen = :unitCostYen, effective_from = :effectiveFrom, effective_to = :effectiveTo,
                    version = :version, updated_at = :updatedAt
                WHERE id = :skuCostId AND sku_id = :skuId AND version = :expectedVersion
                """, costParameters(skuCost).addValue("expectedVersion", expectedVersion));
        if (updatedRows != 1) {
            throw new IllegalStateException("Cost version conflict");
        }
    }

    private void requireReadCommittedTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Cost writes require an enclosing transaction");
        }
        String isolation = jdbcTemplate.getJdbcTemplate().queryForObject(
                "SELECT current_setting('transaction_isolation')", String.class);
        if (!Objects.equals(isolation, "read committed")) {
            throw new IllegalStateException("Cost writes require READ COMMITTED isolation");
        }
    }

    private static MapSqlParameterSource costParameters(SkuCost skuCost) {
        return new MapSqlParameterSource()
                .addValue("skuCostId", skuCost.id())
                .addValue("skuId", skuCost.skuId())
                .addValue("unitCostYen", skuCost.unitCostYen())
                .addValue("effectiveFrom", OffsetDateTime.ofInstant(skuCost.effectiveFrom(), ZoneOffset.UTC))
                .addValue("effectiveTo", skuCost.effectiveTo() == null ? null
                        : OffsetDateTime.ofInstant(skuCost.effectiveTo(), ZoneOffset.UTC))
                .addValue("version", skuCost.version())
                .addValue("updatedAt", OffsetDateTime.ofInstant(skuCost.updatedAt(), ZoneOffset.UTC));
    }

    private static SkuCost mapCost(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            OffsetDateTime effectiveTo = resultSet.getObject("effective_to", OffsetDateTime.class);
            Instant updatedAt = resultSet.getObject("updated_at", OffsetDateTime.class).toInstant();
            return new SkuCost(resultSet.getObject("id", UUID.class), resultSet.getObject("sku_id", UUID.class),
                    resultSet.getLong("unit_cost_yen"),
                    resultSet.getObject("effective_from", OffsetDateTime.class).toInstant(),
                    effectiveTo == null ? null : effectiveTo.toInstant(), resultSet.getLong("version"), updatedAt);
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored cost version is invalid");
        }
    }
}
