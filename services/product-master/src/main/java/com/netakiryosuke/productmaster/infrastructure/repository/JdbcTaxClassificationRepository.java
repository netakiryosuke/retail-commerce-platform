package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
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
public class JdbcTaxClassificationRepository implements TaxClassificationRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final JdbcClient jdbcClient;

    public JdbcTaxClassificationRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbcClient = JdbcClient.create(jdbcTemplate);
    }


    @Override
    public Page<TaxClassification> findByCodeAndStatus(String taxClassificationCode, MasterStatus status, Pageable pageable) {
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
                        status,
                        version,
                        updated_at
                    FROM product_master.tax_classifications
                    WHERE (CAST(:taxClassificationCode AS varchar) IS NULL OR code = CAST(:taxClassificationCode AS varchar))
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
                    ORDER BY code, id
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
                ORDER BY page_rows.code, page_rows.id
                """)
                .param("taxClassificationCode", taxClassificationCode)
                .param("status", status == null ? null : status.name())
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((ResultSetExtractor<Page<TaxClassification>>) resultSet -> {
                    if (!resultSet.next()) {
                        throw new IllegalStateException("Master page count is missing");
                    }
                    long total = resultSet.getLong("total_elements");
                    List<TaxClassification> results = new ArrayList<>();
                    do {
                        if (resultSet.getObject("id", UUID.class) != null) {
                            results.add(map(resultSet, results.size()));
                        }
                    } while (resultSet.next());
                    return new PageImpl<>(results, pageable, total);
                });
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
