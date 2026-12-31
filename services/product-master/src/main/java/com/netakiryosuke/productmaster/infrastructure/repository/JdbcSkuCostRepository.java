package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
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
    public SkuCost save(SkuCost skuCost) {
        if (skuCost.version() == 0) {
            insert(skuCost);
        } else {
            update(skuCost, skuCost.version() - 1);
        }
        return skuCost;
    }

    private void insert(SkuCost skuCost) {
        List<SkuCost> existingCosts = findBySkuIdForUpdate(skuCost.skuId());
        if (skuCost.version() != 0 || existingCosts.stream().anyMatch(skuCost::overlaps)) {
            throw new IllegalStateException("Cost version or period conflict");
        }
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO product_master.sku_costs
                    (id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at)
                VALUES (:skuCostId, :skuId, :unitCostYen, :effectiveFrom, :effectiveTo, :version, :updatedAt)
                """, costParameters(skuCost));
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected inserted row count");
        }
    }

    private void update(SkuCost skuCost, long expectedVersion) {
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
                .addValue("effectiveFrom", PostgresTimestamp.from(skuCost.effectiveFrom()))
                .addValue("effectiveTo", skuCost.effectiveTo() == null ? null
                        : PostgresTimestamp.from(skuCost.effectiveTo()))
                .addValue("version", skuCost.version())
                .addValue("updatedAt", PostgresTimestamp.from(skuCost.updatedAt()));
    }

    private static SkuCost mapCost(ResultSet resultSet, int rowNumber) throws SQLException {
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
