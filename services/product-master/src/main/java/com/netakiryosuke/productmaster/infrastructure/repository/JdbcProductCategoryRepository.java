package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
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
public class JdbcProductCategoryRepository implements ProductCategoryRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcProductCategoryRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<ProductCategory> findById(UUID productCategoryId) {
        return jdbcTemplate.query("""
                SELECT id, code, name, parent_id, status, version, updated_at
                FROM product_master.product_categories
                WHERE id = :productCategoryId
                """, Map.of("productCategoryId", productCategoryId), JdbcProductCategoryRepository::map).stream().findFirst();
    }

    @Override
    public Optional<ProductCategory> findByIdForUpdate(UUID productCategoryId) {
        requireTransaction();
        return jdbcTemplate.query("""
                SELECT id, code, name, parent_id, status, version, updated_at
                FROM product_master.product_categories
                WHERE id = :productCategoryId
                FOR UPDATE
                """, Map.of("productCategoryId", productCategoryId), JdbcProductCategoryRepository::map).stream().findFirst();
    }

    @Override
    public List<ProductCategory> findAllForHierarchyUpdate() {
        requireReadCommittedTransaction();
        jdbcTemplate.getJdbcTemplate().execute("LOCK TABLE product_master.product_categories IN SHARE ROW EXCLUSIVE MODE");
        return jdbcTemplate.query("""
                SELECT id, code, name, parent_id, status, version, updated_at
                FROM product_master.product_categories
                ORDER BY id
                """, JdbcProductCategoryRepository::map);
    }

    @Override
    public void insert(ProductCategory productCategory) {
        requireTransaction();
        jdbcTemplate.update("""
                INSERT INTO product_master.product_categories (id, code, name, parent_id, status, version, updated_at)
                VALUES (:productCategoryId, :code, :name, :parentId, :status, :version, :updatedAt)
                """, parameters(productCategory));
    }

    @Override
    public void update(ProductCategory productCategory, long expectedVersion) {
        requireTransaction();
        if (productCategory.version() != Math.incrementExact(expectedVersion)) {
            throw new IllegalStateException("Master version conflict");
        }
        int updatedRows = jdbcTemplate.update("""
                UPDATE product_master.product_categories
                SET name = :name, parent_id = :parentId, status = :status, version = :version, updated_at = :updatedAt
                WHERE id = :productCategoryId AND code = :code AND version = :expectedVersion AND status = 'ACTIVE'
                """, parameters(productCategory).addValue("expectedVersion", expectedVersion));
        if (updatedRows != 1) {
            throw new IllegalStateException("Master identity, state or version conflict");
        }
    }

    private static MapSqlParameterSource parameters(ProductCategory productCategory) {
        return new MapSqlParameterSource()
                .addValue("productCategoryId", productCategory.id())
                .addValue("code", productCategory.code())
                .addValue("name", productCategory.name())
                .addValue("parentId", productCategory.parentId())
                .addValue("status", productCategory.status().name())
                .addValue("version", productCategory.version())
                .addValue("updatedAt", PostgresTimestamp.from(productCategory.updatedAt()));
    }

    private static ProductCategory map(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            return new ProductCategory(resultSet.getObject("id", UUID.class), resultSet.getString("code"),
                    resultSet.getString("name"), resultSet.getObject("parent_id", UUID.class),
                    MasterStatus.valueOf(resultSet.getString("status")),
                    resultSet.getLong("version"), resultSet.getObject("updated_at", OffsetDateTime.class).toInstant());
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored master state is invalid");
        }
    }

    private void requireReadCommittedTransaction() {
        requireTransaction();
        String isolation = jdbcTemplate.getJdbcTemplate().queryForObject(
                "SELECT current_setting('transaction_isolation')", String.class);
        if (!Objects.equals(isolation, "read committed")) {
            throw new IllegalStateException("Category hierarchy writes require READ COMMITTED isolation");
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Master writes require an enclosing transaction");
        }
    }
}
