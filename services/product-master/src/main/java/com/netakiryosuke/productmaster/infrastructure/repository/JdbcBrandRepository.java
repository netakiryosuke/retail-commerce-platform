package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcBrandRepository implements BrandRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final JdbcClient jdbcClient;

    public JdbcBrandRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbcClient = JdbcClient.create(jdbcTemplate);
    }

    @Override
    public Page<Brand> findByCodeAndNameContainingAndStatus(String brandCode, String brandName,
            MasterStatus status, Pageable pageable) {
        if (pageable == null || pageable.isUnpaged() || pageable.getSort().isSorted()
                || pageable.getPageSize() < 1 || pageable.getPageSize() > 100) {
            throw new IllegalArgumentException("Brand search requires bounded pagination without custom sort");
        }
        return jdbcClient.sql("""
                WITH matching AS (
                    SELECT
                        id,
                        code,
                        name,
                        status,
                        version,
                        updated_at
                    FROM product_master.brands
                    WHERE (CAST(:brandCode AS varchar) IS NULL OR code = CAST(:brandCode AS varchar))
                        AND (CAST(:brandName AS varchar) IS NULL
                            OR strpos(name COLLATE "C", CAST(:brandName AS varchar)) > 0)
                        AND (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))
                ), totals AS (
                    SELECT COUNT(*) AS total_elements
                    FROM matching
                ), page_rows AS (
                    SELECT
                        id,
                        code,
                        name,
                        status,
                        version,
                        updated_at
                    FROM matching
                    ORDER BY code
                    LIMIT :limit OFFSET :offset
                )
                SELECT
                    totals.total_elements,
                    page_rows.id,
                    page_rows.code,
                    page_rows.name,
                    page_rows.status,
                    page_rows.version,
                    page_rows.updated_at
                FROM totals
                LEFT JOIN page_rows ON TRUE
                ORDER BY page_rows.code
                """)
                .param("brandCode", brandCode)
                .param("brandName", brandName)
                .param("status", status == null ? null : status.name())
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((ResultSetExtractor<Page<Brand>>) resultSet -> {
                    if (!resultSet.next()) {
                        throw new IllegalStateException("Brand page count is missing");
                    }
                    long total = resultSet.getLong("total_elements");
                    List<Brand> brands = new ArrayList<>();
                    do {
                        if (resultSet.getObject("id", UUID.class) != null) {
                            brands.add(map(resultSet, brands.size()));
                        }
                    } while (resultSet.next());
                    return new PageImpl<>(brands, pageable, total);
                });
    }

    @Override
    public Optional<Brand> findById(UUID brandId) {
        return jdbcTemplate.query("""
                SELECT id, code, name, status, version, updated_at
                FROM product_master.brands
                WHERE id = :brandId
                """, Map.of("brandId", brandId), JdbcBrandRepository::map).stream().findFirst();
    }

    @Override
    public Optional<Brand> findByCode(String code) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    code,
                    name,
                    status,
                    version,
                    updated_at
                FROM product_master.brands
                WHERE code = :code
                """)
                .param("code", code)
                .query(JdbcBrandRepository::map)
                .optional();
    }

    @Override
    public Optional<Brand> findByIdForUpdate(UUID brandId) {
        requireTransaction();
        return jdbcTemplate.query("""
                SELECT id, code, name, status, version, updated_at
                FROM product_master.brands
                WHERE id = :brandId
                FOR UPDATE
                """, Map.of("brandId", brandId), JdbcBrandRepository::map).stream().findFirst();
    }

    @Override
    public Brand save(Brand brand) {
        if (brand.version() == 0) {
            insert(brand);
        } else {
            update(brand, brand.version() - 1);
        }
        return brand;
    }

    private void insert(Brand brand) {
        requireTransaction();
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO product_master.brands (id, code, name, status, version, updated_at)
                VALUES (:brandId, :code, :name, :status, :version, :updatedAt)
                """, parameters(brand));
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected inserted row count");
        }
    }

    private void update(Brand brand, long expectedVersion) {
        requireTransaction();
        if (brand.version() != Math.incrementExact(expectedVersion)) {
            throw new IllegalStateException("Master version conflict");
        }
        int updatedRows = jdbcTemplate.update("""
                UPDATE product_master.brands
                SET name = :name, status = :status, version = :version, updated_at = :updatedAt
                WHERE id = :brandId AND code = :code AND version = :expectedVersion AND status = 'ACTIVE'
                """, parameters(brand).addValue("expectedVersion", expectedVersion));
        if (updatedRows != 1) {
            throw new IllegalStateException("Master identity, state or version conflict");
        }
    }

    private static MapSqlParameterSource parameters(Brand brand) {
        return new MapSqlParameterSource()
                .addValue("brandId", brand.id())
                .addValue("code", brand.code())
                .addValue("name", brand.name())
                .addValue("status", brand.status().name())
                .addValue("version", brand.version())
                .addValue("updatedAt", PostgresTimestamp.from(brand.updatedAt()));
    }

    private static Brand map(ResultSet resultSet, int rowNumber) throws SQLException {
        UUID id = resultSet.getObject("id", UUID.class);
        String code = resultSet.getString("code");
        String name = resultSet.getString("name");
        String status = resultSet.getString("status");
        long version = resultSet.getLong("version");
        Instant updatedAt = resultSet.getObject("updated_at", OffsetDateTime.class).toInstant();
        try {
            return new Brand(id, code, name, StoredMasterValues.status(status), version, updatedAt);
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored master state is invalid", exception);
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Master writes require an enclosing transaction");
        }
    }
}
