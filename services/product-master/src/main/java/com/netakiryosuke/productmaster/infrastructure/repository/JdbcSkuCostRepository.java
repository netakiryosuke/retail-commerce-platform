package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcSkuCostRepository implements SkuCostRepository {
    private final JdbcClient jdbcClient;

    public JdbcSkuCostRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<SkuCost> findById(UUID skuCostId) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    sku_id,
                    unit_cost_yen,
                    effective_from,
                    effective_to,
                    version,
                    updated_at
                FROM product_master.sku_costs
                WHERE id = :skuCostId
                """)
                .param("skuCostId", skuCostId)
                .query(JdbcSkuCostRepository::mapCost)
                .optional();
    }

    @Override
    public List<SkuCost> findBySkuIdInAndEffectiveAt(List<UUID> skuIds, Instant shipmentOccurredAt) {
        // 保存された期間端点はマイクロ秒精度。切下げた検索時刻は半開区間の所属判定を変えない。
        OffsetDateTime effectiveAt = PostgresTimestamp.from(shipmentOccurredAt.truncatedTo(ChronoUnit.MICROS));
        return jdbcClient.sql("""
                SELECT
                    id,
                    sku_id,
                    unit_cost_yen,
                    effective_from,
                    effective_to,
                    version,
                    updated_at
                FROM product_master.sku_costs
                WHERE sku_id IN (:skuIds)
                  AND effective_from <= :effectiveAt
                  AND (effective_to IS NULL OR :effectiveAt < effective_to)
                ORDER BY sku_id, effective_from, id
                """)
                .param("skuIds", skuIds)
                .param("effectiveAt", effectiveAt)
                .query(JdbcSkuCostRepository::mapCost)
                .list();
    }

    @Override
    public List<SkuCost> findBySkuIdForUpdate(UUID skuId) {
        requireReadCommittedTransaction();
        List<UUID> lockedIds = jdbcClient.sql("""
                SELECT id FROM product_master.skus WHERE id = :skuId FOR UPDATE
                """)
                .param("skuId", skuId)
                .query(UUID.class)
                .list();
        if (lockedIds.isEmpty()) {
            throw new IllegalArgumentException("SKU not found");
        }
        // READ COMMITTEDの別文で、競合TXのコミット結果を取り込んでから比較する。
        return jdbcClient.sql("""
                SELECT
                    id,
                    sku_id,
                    unit_cost_yen,
                    effective_from,
                    effective_to,
                    version,
                    updated_at
                FROM product_master.sku_costs
                WHERE sku_id = :skuId
                ORDER BY effective_from, id
                """)
                .param("skuId", skuId)
                .query(JdbcSkuCostRepository::mapCost)
                .list();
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
        int insertedRows = bindCost(jdbcClient.sql("""
                INSERT INTO product_master.sku_costs
                    (id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at)
                VALUES (:skuCostId, :skuId, :unitCostYen, :effectiveFrom, :effectiveTo, :version, :updatedAt)
                """), skuCost).update();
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
        int updatedRows = bindCost(jdbcClient.sql("""
                UPDATE product_master.sku_costs
                SET unit_cost_yen = :unitCostYen, effective_from = :effectiveFrom, effective_to = :effectiveTo,
                    version = :version, updated_at = :updatedAt
                WHERE id = :skuCostId AND sku_id = :skuId AND version = :expectedVersion
                """), skuCost)
                .param("expectedVersion", expectedVersion)
                .update();
        if (updatedRows != 1) {
            throw new IllegalStateException("Cost version conflict");
        }
    }

    private void requireReadCommittedTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Cost writes require an enclosing transaction");
        }
        String isolation = jdbcClient.sql("SELECT current_setting('transaction_isolation')")
                .query(String.class)
                .single();
        if (!Objects.equals(isolation, "read committed")) {
            throw new IllegalStateException("Cost writes require READ COMMITTED isolation");
        }
    }

    private static JdbcClient.StatementSpec bindCost(JdbcClient.StatementSpec statement, SkuCost skuCost) {
        return statement
                .param("skuCostId", skuCost.id())
                .param("skuId", skuCost.skuId())
                .param("unitCostYen", skuCost.unitCostYen())
                .param("effectiveFrom", PostgresTimestamp.from(skuCost.effectiveFrom()))
                .param("effectiveTo", skuCost.effectiveTo() == null ? null
                        : PostgresTimestamp.from(skuCost.effectiveTo()))
                .param("version", skuCost.version())
                .param("updatedAt", PostgresTimestamp.from(skuCost.updatedAt()));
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
