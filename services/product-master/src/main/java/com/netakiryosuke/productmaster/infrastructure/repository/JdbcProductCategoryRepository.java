package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcProductCategoryRepository implements ProductCategoryRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final JdbcClient jdbcClient;

    public JdbcProductCategoryRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbcClient = JdbcClient.create(jdbcTemplate);
    }


    @Override
    public Page<ProductCategory> findByCodeAndNameContainingAndParentIdAndStatus(String categoryCode, String categoryName, UUID parentCategoryId, MasterStatus status, Pageable pageable) {
        if (pageable == null || pageable.isUnpaged() || pageable.getSort().isSorted()
                || pageable.getPageSize() < 1 || pageable.getPageSize() > 100) {
            throw new IllegalArgumentException("Master search requires bounded pagination without custom sort");
        }
        return jdbcClient.sql("""
                WITH matching AS (
                    SELECT
                        id,
                        code,
                        name,
                        parent_id,
                        status,
                        version,
                        updated_at
                    FROM product_master.product_categories
                    WHERE (CAST(:categoryCode AS varchar) IS NULL OR code = CAST(:categoryCode AS varchar))
                        AND (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))
                        AND (CAST(:categoryName AS varchar) IS NULL
                            OR strpos(name COLLATE "C", CAST(:categoryName AS varchar)) > 0)
                        AND (CAST(:parentCategoryId AS uuid) IS NULL OR parent_id = CAST(:parentCategoryId AS uuid))
                ), totals AS (
                    SELECT COUNT(*) AS total_elements
                    FROM matching
                ), page_rows AS (
                    SELECT
                        id,
                        code,
                        name,
                        parent_id,
                        status,
                        version,
                        updated_at
                    FROM matching
                    ORDER BY code, id
                    LIMIT :limit OFFSET :offset
                )
                SELECT
                    totals.total_elements,
                    page_rows.id,
                    page_rows.code,
                    page_rows.name,
                    page_rows.parent_id,
                    page_rows.status,
                    page_rows.version,
                    page_rows.updated_at
                FROM totals
                LEFT JOIN page_rows ON TRUE
                ORDER BY page_rows.code, page_rows.id
                """)
                .param("categoryCode", categoryCode)
                .param("categoryName", categoryName)
                .param("parentCategoryId", parentCategoryId)
                .param("status", status == null ? null : status.name())
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((ResultSetExtractor<Page<ProductCategory>>) resultSet -> {
                    if (!resultSet.next()) {
                        throw new IllegalStateException("Master page count is missing");
                    }
                    long total = resultSet.getLong("total_elements");
                    List<ProductCategory> results = new ArrayList<>();
                    do {
                        if (resultSet.getObject("id", UUID.class) != null) {
                            results.add(map(resultSet, results.size()));
                        }
                    } while (resultSet.next());
                    return new PageImpl<>(results, pageable, total);
                });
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
    public Optional<ProductCategory> findByCode(String code) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    code,
                    name,
                    parent_id,
                    status,
                    version,
                    updated_at
                FROM product_master.product_categories
                WHERE code = :code
                """)
                .param("code", code)
                .query(JdbcProductCategoryRepository::map)
                .optional();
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
    public List<ProductCategory> findAllByOrderByIdAscForUpdate() {
        requireReadCommittedTransaction();
        jdbcTemplate.getJdbcTemplate().execute("LOCK TABLE product_master.product_categories IN SHARE ROW EXCLUSIVE MODE");
        return jdbcTemplate.query("""
                SELECT id, code, name, parent_id, status, version, updated_at
                FROM product_master.product_categories
                ORDER BY id
                """, JdbcProductCategoryRepository::map);
    }

    @Override
    public ProductCategory save(ProductCategory productCategory) {
        if (productCategory.version() == 0) {
            insert(productCategory);
        } else {
            update(productCategory, productCategory.version() - 1);
        }
        return productCategory;
    }

    private void insert(ProductCategory productCategory) {
        requireTransaction();
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO product_master.product_categories (id, code, name, parent_id, status, version, updated_at)
                VALUES (:productCategoryId, :code, :name, :parentId, :status, :version, :updatedAt)
                """, parameters(productCategory));
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected inserted row count");
        }
    }

    private void update(ProductCategory productCategory, long expectedVersion) {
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
        UUID id = resultSet.getObject("id", UUID.class);
        String code = resultSet.getString("code");
        String name = resultSet.getString("name");
        UUID parentId = resultSet.getObject("parent_id", UUID.class);
        String status = resultSet.getString("status");
        long version = resultSet.getLong("version");
        Instant updatedAt = resultSet.getObject("updated_at", OffsetDateTime.class).toInstant();
        try {
            return new ProductCategory(id, code, name, parentId, StoredMasterValues.status(status), version, updatedAt);
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored master state is invalid", exception);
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
