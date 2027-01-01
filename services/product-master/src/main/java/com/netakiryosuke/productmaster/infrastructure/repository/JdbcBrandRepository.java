package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
