package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class ProductPersistenceFixture {
    static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    final String applicationName;
    final NamedParameterJdbcTemplate jdbcTemplate;
    final JdbcProductRepository productRepository;
    final JdbcBrandRepository brandRepository;
    final JdbcProductCategoryRepository categoryRepository;
    final JdbcTaxClassificationRepository taxClassificationRepository;
    final JdbcSkuCostRepository costRepository;
    final TransactionTemplate transactionTemplate;

    ProductPersistenceFixture() {
        this(System.getenv("PRODUCT_MASTER_JDBC_TEST_MARKER"));
    }

    ProductPersistenceFixture(String marker) {
        String url = System.getenv("PRODUCT_MASTER_JDBC_TEST_URL");
        String user = System.getenv("PRODUCT_MASTER_JDBC_TEST_USER");
        String password = System.getenv("PRODUCT_MASTER_JDBC_TEST_PASSWORD");
        requireDisposableConfiguration(url, user, marker);
        applicationName = "product-persistence-" + UUID.randomUUID();
        DriverManagerDataSource dataSource = new DisposableDataSource(url, user, password, marker, applicationName);
        jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
        // 接続を取得するたびにマーカーを照合する。初回も書き込み前に失敗させる。
        if (!Objects.equals(jdbcTemplate.getJdbcTemplate().queryForObject("SELECT 1", Integer.class), 1)) {
            throw new IllegalStateException("Disposable PostgreSQL fixture not verified");
        }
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
        brandRepository.save(new Brand(brandId, "B-" + brandId, "ブランド", MasterStatus.ACTIVE, 0, NOW));
        categoryRepository.save(new ProductCategory(categoryId, "C-" + categoryId, "分類", null,
                MasterStatus.ACTIVE, 0, NOW));
        taxClassificationRepository.save(new TaxClassification(taxClassificationId, "T-" + taxClassificationId,
                "税分類", MasterStatus.ACTIVE, 0, NOW));
        Sku sku = new Sku(UUID.randomUUID(), productId, "S-" + productId, null, "赤", null,
                taxClassificationId, new StandardPrice(1000, StandardPriceType.INCLUSIVE),
                true, true, MasterStatus.ACTIVE, 0, NOW);
        Product product = new Product(productId, "P-" + productId, "商品", brandId, categoryId,
                MasterStatus.ACTIVE, 0, NOW, List.of(sku));
        productRepository.save(product);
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
    private static void requireDisposableConfiguration(String url, String user, String marker) {
        if (marker == null || !marker.matches("[0-9a-f]{64}")
                || !Objects.equals(user, "product_master_app")
                || url == null || !url.matches("jdbc:postgresql://[0-9.]+:5432/product_master")) {
            throw new IllegalStateException("Disposable PostgreSQL fixture not configured");
        }
        String address = url.substring("jdbc:postgresql://".length(), url.indexOf(":5432"));
        String[] octets = address.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
        }
        int[] values = new int[4];
        for (int index = 0; index < octets.length; index++) {
            if (!octets[index].matches("0|[1-9][0-9]{0,2}")) {
                throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
            }
            values[index] = Integer.parseInt(octets[index]);
            if (values[index] > 255) {
                throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
            }
        }
        if (!(values[0] == 10 || (values[0] == 172 && values[1] >= 16 && values[1] <= 31)
                || (values[0] == 192 && values[1] == 168))) {
            throw new IllegalStateException("Disposable PostgreSQL fixture requires a private IPv4 address");
        }
    }

    private static final class DisposableDataSource extends DriverManagerDataSource {
        private final String marker;
        private final String applicationName;

        private DisposableDataSource(String url, String user, String password, String marker, String applicationName) {
            super(url, user, password);
            this.marker = marker;
            this.applicationName = applicationName;
            Properties properties = new Properties();
            properties.setProperty("ApplicationName", applicationName);
            setConnectionProperties(properties);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return verifyDisposableConnection(super.getConnection());
        }

        @Override
        public Connection getConnection(String user, String password) throws SQLException {
            return verifyDisposableConnection(super.getConnection(user, password));
        }

        private Connection verifyDisposableConnection(Connection connection) throws SQLException {
            boolean verified = false;
            try {
                requireVerifiedIdentity(connection);
                verified = true;
                return connection;
            } catch (SQLException exception) {
                throw new SQLException("Disposable PostgreSQL fixture identity not verified", exception);
            } finally {
                if (!verified) {
                    connection.close();
                }
            }
        }

        private void requireVerifiedIdentity(Connection connection) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT current_user = 'product_master_app'
                        AND current_database() = 'product_master'
                        AND current_schema() = 'product_master'
                        AND current_setting('application_name') = ?
                        AND NOT (
                            SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
                            FROM pg_roles WHERE rolname = current_user
                        )
                        AND EXISTS (
                            SELECT 1 FROM product_master.persistence_test_marker WHERE token = ?
                        )
                    """)) {
                statement.setString(1, applicationName);
                statement.setString(2, marker);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next() || !result.getBoolean(1)) {
                        throw new SQLException("Disposable PostgreSQL fixture identity not verified");
                    }
                }
            }
        }
    }
}
