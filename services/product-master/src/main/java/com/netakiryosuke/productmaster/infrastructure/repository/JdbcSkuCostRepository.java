package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import com.netakiryosuke.productmaster.infrastructure.dao.SkuCostDao;
import com.netakiryosuke.productmaster.infrastructure.dto.SkuCostSearchRow;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcSkuCostRepository implements SkuCostRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final SkuCostDao skuCostDao;

    public JdbcSkuCostRepository(NamedParameterJdbcTemplate jdbcTemplate, SkuCostDao skuCostDao) {
        this.jdbcTemplate = jdbcTemplate;
        this.skuCostDao = skuCostDao;
    }

    @Override
    public Optional<SkuCost> findById(UUID skuCostId) {
        List<SkuCost> costs = jdbcTemplate.query("""
                SELECT id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at
                FROM product_master.sku_costs
                WHERE id = :skuCostId
                """, Map.of("skuCostId", skuCostId), SkuCostDao::mapCost);
        return costs.stream().findFirst();
    }

    @Override
    public List<SkuCost> findBySkuIdInAndEffectiveAt(List<UUID> skuIds, Instant shipmentOccurredAt) {
        return skuCostDao.selectEffectiveBySkuIds(skuIds, shipmentOccurredAt);
    }

    @Override
    public Page<SkuCost> findBySkuIdAndEffectiveAt(UUID skuId, Instant effectiveAt, Pageable pageable) {
        if (pageable.isUnpaged() || pageable.getSort().isSorted()) {
            throw new IllegalArgumentException("Cost search requires pagination without custom sort");
        }
        List<SkuCostSearchRow> rows = skuCostDao.selectPage(skuId, effectiveAt,
                pageable.getPageSize(), pageable.getOffset());
        if (rows.isEmpty()) {
            throw new IllegalStateException("Cost page count is missing");
        }
        List<SkuCost> costs = new ArrayList<>();
        for (SkuCostSearchRow row : rows) {
            if (row.id() != null) {
                try {
                    costs.add(new SkuCost(row.id(), row.skuId(), row.unitCostYen(), row.effectiveFrom().toInstant(),
                            row.effectiveTo() == null ? null : row.effectiveTo().toInstant(), row.version(),
                            row.updatedAt().toInstant()));
                } catch (IllegalArgumentException | ConstraintViolationException | NullPointerException exception) {
                    throw new IllegalStateException("Stored cost version is invalid", exception);
                }
            }
        }
        return new PageImpl<>(costs, pageable, rows.getFirst().totalElements());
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
        return jdbcTemplate.query("""
                SELECT id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at
                FROM product_master.sku_costs
                WHERE sku_id = :skuId
                ORDER BY effective_from, id
                """, Map.of("skuId", skuId), SkuCostDao::mapCost);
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
}
