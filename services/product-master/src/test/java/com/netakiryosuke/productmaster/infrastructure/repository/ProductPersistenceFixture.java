package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class ProductPersistenceFixture {
    static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    final NamedParameterJdbcTemplate jdbcTemplate;
    final JdbcProductRepository productRepository;
    final JdbcBrandRepository brandRepository;
    final JdbcProductCategoryRepository categoryRepository;
    final JdbcTaxClassificationRepository taxClassificationRepository;
    final JdbcSkuCostRepository costRepository;
    final TransactionTemplate transactionTemplate;

    ProductPersistenceFixture() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                System.getenv("PRODUCT_MASTER_JDBC_TEST_URL"),
                System.getenv("PRODUCT_MASTER_JDBC_TEST_USER"),
                System.getenv("PRODUCT_MASTER_JDBC_TEST_PASSWORD"));
        jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
        productRepository = new JdbcProductRepository(jdbcTemplate);
        brandRepository = new JdbcBrandRepository(jdbcTemplate);
        categoryRepository = new JdbcProductCategoryRepository(jdbcTemplate);
        taxClassificationRepository = new JdbcTaxClassificationRepository(jdbcTemplate);
        costRepository = new JdbcSkuCostRepository(jdbcTemplate);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactionTemplate.setTimeout(20);
    }

    Product registerProduct() {
        UUID brandId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID taxClassificationId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        brandRepository.insert(new Brand(brandId, "B-" + brandId, "ブランド", MasterStatus.ACTIVE, 0, NOW));
        categoryRepository.insert(new ProductCategory(categoryId, "C-" + categoryId, "分類", null,
                MasterStatus.ACTIVE, 0, NOW));
        taxClassificationRepository.insert(new TaxClassification(taxClassificationId, "T-" + taxClassificationId,
                "税分類", MasterStatus.ACTIVE, 0, NOW));
        Sku sku = new Sku(UUID.randomUUID(), productId, "S-" + productId, null, "赤", null,
                taxClassificationId, new StandardPrice(1000, StandardPriceType.INCLUSIVE),
                true, true, MasterStatus.ACTIVE, 0, NOW);
        Product product = new Product(productId, "P-" + productId, "商品", brandId, categoryId,
                MasterStatus.ACTIVE, 0, NOW, List.of(sku));
        productRepository.insert(product);
        return product;
    }

    void removeFixture(Product product) {
        transactionTemplate.executeWithoutResult(transaction -> {
            Sku sku = product.skus().getFirst();
            jdbcTemplate.update("DELETE FROM product_master.sku_costs WHERE sku_id = :skuId", Map.of("skuId", sku.id()));
            jdbcTemplate.update("DELETE FROM product_master.skus WHERE id = :skuId", Map.of("skuId", sku.id()));
            jdbcTemplate.update("DELETE FROM product_master.products WHERE id = :productId", Map.of("productId", product.id()));
            jdbcTemplate.update("DELETE FROM product_master.brands WHERE id = :brandId", Map.of("brandId", product.brandId()));
            jdbcTemplate.update("DELETE FROM product_master.product_categories WHERE id = :categoryId",
                    Map.of("categoryId", product.categoryId()));
            jdbcTemplate.update("DELETE FROM product_master.tax_classifications WHERE id = :taxClassificationId",
                    Map.of("taxClassificationId", sku.taxClassificationId()));
        });
    }
}
