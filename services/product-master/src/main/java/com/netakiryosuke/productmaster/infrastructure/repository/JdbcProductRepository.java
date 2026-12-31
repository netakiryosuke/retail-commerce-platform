package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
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
public class JdbcProductRepository implements ProductRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcProductRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<Product> findById(UUID productId) {
        return jdbcTemplate.query("""
                SELECT products.id AS product_id, products.code AS product_code, products.name AS product_name,
                       products.brand_id, products.category_id, products.status AS product_status,
                       products.version AS product_version, products.updated_at AS product_updated_at,
                       skus.id AS sku_id, skus.code AS sku_code, skus.jan, skus.color, skus.size,
                       skus.tax_classification_id, skus.standard_price_yen, skus.standard_price_type,
                       skus.point_earn_allowed, skus.point_redeem_allowed, skus.status AS sku_status,
                       skus.version AS sku_version, skus.updated_at AS sku_updated_at
                FROM product_master.products
                LEFT JOIN product_master.skus ON skus.product_id = products.id
                WHERE products.id = :productId
                ORDER BY skus.id
                """, Map.of("productId", productId), JdbcProductRepository::mapProduct);
    }

    @Override
    public Optional<Product> findByIdForUpdate(UUID productId) {
        requireTransaction();
        List<UUID> lockedIds = jdbcTemplate.queryForList("""
                SELECT id FROM product_master.products WHERE id = :productId FOR UPDATE
                """, Map.of("productId", productId), UUID.class);
        return lockedIds.isEmpty() ? Optional.empty() : findById(productId);
    }

    @Override
    public boolean existsByBrandIdAndStatus(UUID brandId, MasterStatus status) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM product_master.products WHERE brand_id = :brandId AND status = :status)
                """, Map.of("brandId", brandId, "status", status.name()), Boolean.class));
    }

    @Override
    public boolean existsByCategoryIdAndStatus(UUID categoryId, MasterStatus status) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM product_master.products WHERE category_id = :categoryId AND status = :status)
                """, Map.of("categoryId", categoryId, "status", status.name()), Boolean.class));
    }

    @Override
    public boolean existsBySkusTaxClassificationIdAndSkusStatus(UUID taxClassificationId, MasterStatus status) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM product_master.skus WHERE tax_classification_id = :taxClassificationId
                               AND status = :status)
                """, Map.of("taxClassificationId", taxClassificationId, "status", status.name()), Boolean.class));
    }

    @Override
    public Product save(Product product) {
        if (product.version() == 0) {
            insert(product);
        } else {
            update(product, product.version() - 1);
        }
        return product;
    }

    private void insert(Product product) {
        requireTransaction();
        requireTimestampPrecision(product);
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO product_master.products
                    (id, code, name, brand_id, category_id, status, version, updated_at)
                VALUES (:productId, :code, :name, :brandId, :categoryId, :status, :version, :updatedAt)
                """, productParameters(product));
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected inserted row count");
        }
        for (Sku sku : product.skus()) {
            insertSku(sku);
        }
    }

    private void update(Product product, long expectedVersion) {
        requireTransaction();
        requireTimestampPrecision(product);
        Product current = findByIdForUpdate(product.id())
                .orElseThrow(() -> new IllegalStateException("Product not found"));
        if (current.version() != expectedVersion || product.version() != Math.incrementExact(expectedVersion)
                || !Objects.equals(current.code(), product.code())
                || current.status() != MasterStatus.ACTIVE) {
            throw new IllegalStateException("Product identity, state or version conflict");
        }
        Map<UUID, Sku> existingSkus = new HashMap<>();
        current.skus().forEach(sku -> existingSkus.put(sku.id(), sku));
        List<Sku> addedSkus = new ArrayList<>();
        Map<Sku, Sku> changedSkus = new HashMap<>();
        for (Sku sku : product.skus()) {
            Sku existing = existingSkus.remove(sku.id());
            if (existing == null) {
                if (sku.version() != 0 || sku.status() != MasterStatus.ACTIVE) {
                    throw new IllegalStateException("Invalid new SKU state");
                }
                addedSkus.add(sku);
            } else if (!existing.equals(sku)) {
                validateSkuUpdate(existing, sku);
                changedSkus.put(existing, sku);
            }
        }
        if (!existingSkus.isEmpty()) {
            throw new IllegalStateException("SKU history cannot be removed");
        }
        changedSkus.forEach(this::updateSku);
        addedSkus.forEach(this::insertSku);
        int updatedRows = jdbcTemplate.update("""
                UPDATE product_master.products
                SET name = :name, brand_id = :brandId, category_id = :categoryId,
                    status = :status, version = :version, updated_at = :updatedAt
                WHERE id = :productId AND version = :expectedVersion
                """, productParameters(product).addValue("expectedVersion", expectedVersion));
        if (updatedRows != 1) {
            throw new IllegalStateException("Product version conflict");
        }
    }

    private void insertSku(Sku sku) {
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO product_master.skus
                    (id, product_id, code, jan, color, size, tax_classification_id, standard_price_yen,
                     standard_price_type, point_earn_allowed, point_redeem_allowed, status, version, updated_at)
                VALUES (:skuId, :productId, :code, :jan, :color, :size, :taxClassificationId, :standardPriceYen,
                        :standardPriceType, :pointEarnAllowed, :pointRedeemAllowed, :status, :version, :updatedAt)
                """, skuParameters(sku));
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected inserted row count");
        }
    }

    private static void validateSkuUpdate(Sku existing, Sku sku) {
        if (!Objects.equals(existing.code(), sku.code()) || !existing.productId().equals(sku.productId())
                || existing.status() != MasterStatus.ACTIVE
                || sku.version() != Math.incrementExact(existing.version())) {
            throw new IllegalStateException("SKU identity, state or version conflict");
        }
    }

    private void updateSku(Sku existing, Sku sku) {
        int updatedRows = jdbcTemplate.update("""
                UPDATE product_master.skus
                SET jan = :jan, color = :color, size = :size, tax_classification_id = :taxClassificationId,
                    standard_price_yen = :standardPriceYen, standard_price_type = :standardPriceType,
                    point_earn_allowed = :pointEarnAllowed, point_redeem_allowed = :pointRedeemAllowed,
                    status = :status, version = :version, updated_at = :updatedAt
                WHERE id = :skuId AND product_id = :productId AND version = :expectedVersion
                """, skuParameters(sku).addValue("expectedVersion", existing.version()));
        if (updatedRows != 1) {
            throw new IllegalStateException("SKU version conflict");
        }
    }

    private static MapSqlParameterSource productParameters(Product product) {
        return new MapSqlParameterSource()
                .addValue("productId", product.id())
                .addValue("code", product.code())
                .addValue("name", product.name())
                .addValue("brandId", product.brandId())
                .addValue("categoryId", product.categoryId())
                .addValue("status", product.status().name())
                .addValue("version", product.version())
                .addValue("updatedAt", PostgresTimestamp.from(product.updatedAt()));
    }

    private static MapSqlParameterSource skuParameters(Sku sku) {
        return new MapSqlParameterSource()
                .addValue("skuId", sku.id())
                .addValue("productId", sku.productId())
                .addValue("code", sku.code())
                .addValue("jan", sku.jan())
                .addValue("color", sku.color())
                .addValue("size", sku.size())
                .addValue("taxClassificationId", sku.taxClassificationId())
                .addValue("standardPriceYen", sku.standardPrice().yen())
                .addValue("standardPriceType", sku.standardPrice().type().name())
                .addValue("pointEarnAllowed", sku.pointEarnAllowed())
                .addValue("pointRedeemAllowed", sku.pointRedeemAllowed())
                .addValue("status", sku.status().name())
                .addValue("version", sku.version())
                .addValue("updatedAt", PostgresTimestamp.from(sku.updatedAt()));
    }

    private static Optional<Product> mapProduct(ResultSet resultSet) throws SQLException {
        if (!resultSet.next()) {
            return Optional.empty();
        }
        UUID productId = resultSet.getObject("product_id", UUID.class);
        String code = resultSet.getString("product_code");
        String name = resultSet.getString("product_name");
        UUID brandId = resultSet.getObject("brand_id", UUID.class);
        UUID categoryId = resultSet.getObject("category_id", UUID.class);
        String status = resultSet.getString("product_status");
        long version = resultSet.getLong("product_version");
        Instant updatedAt = resultSet.getObject("product_updated_at", OffsetDateTime.class).toInstant();
        List<Sku> skus = new ArrayList<>();
        do {
            UUID skuId = resultSet.getObject("sku_id", UUID.class);
            if (skuId != null) {
                skus.add(mapSku(resultSet, productId, skuId));
            }
        } while (resultSet.next());
        try {
            return Optional.of(new Product(productId, code, name, brandId, categoryId,
                    StoredMasterValues.status(status), version, updatedAt, skus));
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored product aggregate is invalid", exception);
        }
    }

    private static Sku mapSku(ResultSet resultSet, UUID productId, UUID skuId) throws SQLException {
        String code = resultSet.getString("sku_code");
        String jan = resultSet.getString("jan");
        String color = resultSet.getString("color");
        String size = resultSet.getString("size");
        UUID taxClassificationId = resultSet.getObject("tax_classification_id", UUID.class);
        long standardPriceYen = resultSet.getLong("standard_price_yen");
        String standardPriceType = resultSet.getString("standard_price_type");
        Boolean pointEarnAllowed = resultSet.getObject("point_earn_allowed", Boolean.class);
        Boolean pointRedeemAllowed = resultSet.getObject("point_redeem_allowed", Boolean.class);
        String status = resultSet.getString("sku_status");
        long version = resultSet.getLong("sku_version");
        Instant updatedAt = resultSet.getObject("sku_updated_at", OffsetDateTime.class).toInstant();
        try {
            return new Sku(skuId, productId, code, jan, color, size, taxClassificationId,
                    new StandardPrice(standardPriceYen, StoredMasterValues.priceType(standardPriceType)),
                    pointEarnAllowed, pointRedeemAllowed, StoredMasterValues.status(status), version, updatedAt);
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored SKU state is invalid", exception);
        }
    }

    private static void requireTimestampPrecision(Product product) {
        PostgresTimestamp.requirePrecision(product.updatedAt());
        for (Sku sku : product.skus()) {
            PostgresTimestamp.requirePrecision(sku.updatedAt());
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Product writes require an enclosing transaction");
        }
    }
}
