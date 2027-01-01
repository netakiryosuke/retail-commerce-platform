package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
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
public class JdbcTaxClassificationRepository implements TaxClassificationRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final JdbcClient jdbcClient;

    public JdbcTaxClassificationRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbcClient = JdbcClient.create(jdbcTemplate);
    }

    @Override
    public Optional<TaxClassification> findById(UUID taxClassificationId) {
        return jdbcTemplate.query("""
                SELECT id, code, name, status, version, updated_at
                FROM product_master.tax_classifications
                WHERE id = :taxClassificationId
                """, Map.of("taxClassificationId", taxClassificationId), JdbcTaxClassificationRepository::map).stream().findFirst();
    }

    @Override
    public Optional<TaxClassification> findByCode(String code) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    code,
                    name,
                    status,
                    version,
                    updated_at
                FROM product_master.tax_classifications
                WHERE code = :code
                """)
                .param("code", code)
                .query(JdbcTaxClassificationRepository::map)
                .optional();
    }

    @Override
    public Optional<TaxClassification> findByIdForUpdate(UUID taxClassificationId) {
        requireTransaction();
        return jdbcTemplate.query("""
                SELECT id, code, name, status, version, updated_at
                FROM product_master.tax_classifications
                WHERE id = :taxClassificationId
                FOR UPDATE
                """, Map.of("taxClassificationId", taxClassificationId), JdbcTaxClassificationRepository::map).stream().findFirst();
    }

    @Override
    public TaxClassification save(TaxClassification taxClassification) {
        if (taxClassification.version() == 0) {
            insert(taxClassification);
        } else {
            update(taxClassification, taxClassification.version() - 1);
        }
        return taxClassification;
    }

    private void insert(TaxClassification taxClassification) {
        requireTransaction();
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO product_master.tax_classifications (id, code, name, status, version, updated_at)
                VALUES (:taxClassificationId, :code, :name, :status, :version, :updatedAt)
                """, parameters(taxClassification));
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected inserted row count");
        }
    }

    private void update(TaxClassification taxClassification, long expectedVersion) {
        requireTransaction();
        if (taxClassification.version() != Math.incrementExact(expectedVersion)) {
            throw new IllegalStateException("Master version conflict");
        }
        int updatedRows = jdbcTemplate.update("""
                UPDATE product_master.tax_classifications
                SET name = :name, status = :status, version = :version, updated_at = :updatedAt
                WHERE id = :taxClassificationId AND code = :code AND version = :expectedVersion AND status = 'ACTIVE'
                """, parameters(taxClassification).addValue("expectedVersion", expectedVersion));
        if (updatedRows != 1) {
            throw new IllegalStateException("Master identity, state or version conflict");
        }
    }

    private static MapSqlParameterSource parameters(TaxClassification taxClassification) {
        return new MapSqlParameterSource()
                .addValue("taxClassificationId", taxClassification.id())
                .addValue("code", taxClassification.code())
                .addValue("name", taxClassification.name())
                .addValue("status", taxClassification.status().name())
                .addValue("version", taxClassification.version())
                .addValue("updatedAt", PostgresTimestamp.from(taxClassification.updatedAt()));
    }

    private static TaxClassification map(ResultSet resultSet, int rowNumber) throws SQLException {
        UUID id = resultSet.getObject("id", UUID.class);
        String code = resultSet.getString("code");
        String name = resultSet.getString("name");
        String status = resultSet.getString("status");
        long version = resultSet.getLong("version");
        Instant updatedAt = resultSet.getObject("updated_at", OffsetDateTime.class).toInstant();
        try {
            return new TaxClassification(id, code, name, StoredMasterValues.status(status), version, updatedAt);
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
