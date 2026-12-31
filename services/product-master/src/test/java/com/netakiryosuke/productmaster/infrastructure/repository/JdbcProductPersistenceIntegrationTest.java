package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcProductPersistenceIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant FUTURE = Instant.parse("2027-02-01T00:00:00Z");

    private NamedParameterJdbcTemplate jdbcTemplate;
    private JdbcProductRepository productRepository;
    private JdbcBrandRepository brandRepository;
    private JdbcProductCategoryRepository categoryRepository;
    private JdbcTaxClassificationRepository taxClassificationRepository;
    private JdbcSkuCostRepository costRepository;
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    @DisplayName("検証専用PostgreSQL接続を準備する")
    void setUp() {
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

    @Test
    @DisplayName("実DBで商品・SKUと参照マスタを復元し、SKU追加と版更新を保持する")
    void persistsAggregateAndReferences() {
        transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Product initial = registerProduct();
                Sku firstSku = initial.skus().getFirst();
                Product restored = productRepository.findByIdForUpdate(initial.id()).orElseThrow();
                Assertions.assertThat(restored).isEqualTo(initial);
                Assertions.assertThat(brandRepository.findById(initial.brandId())).isPresent();
                Assertions.assertThat(categoryRepository.findById(initial.categoryId())).isPresent();
                Assertions.assertThat(taxClassificationRepository.findById(firstSku.taxClassificationId())).isPresent();

                Sku secondSku = new Sku(UUID.randomUUID(), initial.id(), "SKU-" + UUID.randomUUID(),
                        null, "赤 ", null, firstSku.taxClassificationId(), firstSku.standardPrice(),
                        false, true, MasterStatus.ACTIVE, 0, NOW);
                Product updated = restored.addSku(secondSku, NOW);
                productRepository.update(updated, restored.version());

                Product result = productRepository.findById(initial.id()).orElseThrow();
                Assertions.assertThat(result.version()).isEqualTo(1);
                Assertions.assertThat(result.skus()).containsExactlyInAnyOrder(firstSku, secondSku);
                Assertions.assertThat(result.lookupSku(secondSku.id()).color()).isEqualTo("赤 ");
                Assertions.assertThatThrownBy(() -> productRepository.update(updated, 0))
                        .isInstanceOf(IllegalStateException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("実DBで原価期間を接続し、重複を拒否する")
    void persistsNonOverlappingCostPeriods() {
        transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Sku sku = registerProduct().skus().getFirst();
                SkuCost current = cost(sku.id(), NOW, null);
                costRepository.insert(current);
                costRepository.update(current.closeForSuccessor(FUTURE, NOW), current.version());
                SkuCost next = cost(sku.id(), FUTURE, null);
                costRepository.insert(next);
                List<SkuCost> persisted = costRepository.findBySkuIdForUpdate(sku.id());
                Assertions.assertThat(persisted).hasSize(2);
                Assertions.assertThat(persisted.getFirst().effectiveTo()).isEqualTo(FUTURE);
                Assertions.assertThat(costRepository.findById(next.id())).contains(next);

                SkuCost overlapping = cost(sku.id(), NOW.plusSeconds(60), FUTURE.plusSeconds(60));
                Assertions.assertThatThrownBy(() -> costRepository.insert(overlapping))
                        .isInstanceOf(IllegalStateException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("同一SKUの原価期間を競合登録しても、先勝ちの1件だけを保存する")
    void serializesConcurrentCostWrites() throws Exception {
        Product product = transactionTemplate.execute(transaction -> registerProduct());
        UUID skuId = product.skus().getFirst().id();
        SkuCost first = cost(skuId, NOW, FUTURE);
        SkuCost second = cost(skuId, NOW.plusSeconds(60), FUTURE.plusSeconds(60));
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch contenderStarted = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> winner = executor.submit(() -> transactionTemplate.executeWithoutResult(transaction -> {
                costRepository.insert(first);
                inserted.countDown();
                await(allowCommit);
            }));
            try {
                await(inserted);
                Future<?> contender = executor.submit(() -> transactionTemplate.executeWithoutResult(transaction -> {
                    contenderStarted.countDown();
                    Assertions.assertThatThrownBy(() -> costRepository.insert(second))
                            .isInstanceOf(IllegalStateException.class);
                    transaction.setRollbackOnly();
                }));
                await(contenderStarted);
                awaitBlockedTransaction();
                allowCommit.countDown();
                winner.get(15, TimeUnit.SECONDS);
                contender.get(15, TimeUnit.SECONDS);
                Assertions.assertThat(costRepository.findById(first.id())).contains(first);
                Assertions.assertThat(costRepository.findById(second.id())).isEmpty();
            } finally {
                allowCommit.countDown();
            }
        } finally {
            removeFixture(product);
        }
    }

    private Product registerProduct() {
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

    private static SkuCost cost(UUID skuId, Instant effectiveFrom, Instant effectiveTo) {
        return new SkuCost(UUID.randomUUID(), skuId, 700, effectiveFrom, effectiveTo, 0, NOW);
    }

    private static void await(CountDownLatch latch) {
        try {
            Assertions.assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test interrupted", exception);
        }
    }

    private void awaitBlockedTransaction() throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            Boolean blocked = jdbcTemplate.getJdbcTemplate().queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM pg_stat_activity WHERE datname = current_database()
                        AND usename = current_user AND cardinality(pg_blocking_pids(pid)) > 0
                    )
                    """, Boolean.class);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(50);
        }
        Assertions.fail("Contending PostgreSQL session did not wait on the lock");
    }

    private void removeFixture(Product product) {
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
