package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcProductPersistenceIntegrationTest {
    private static final Instant NOW = ProductPersistenceFixture.NOW;

    @Test
    @DisplayName("実DBで商品・SKUと参照マスタを復元し、SKU追加と版更新を保持する")
    void persistsAggregateAndReferences() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Product initial = fixture.registerProduct();
                Sku firstSku = initial.skus().getFirst();
                Product restored = fixture.productRepository.findByIdForUpdate(initial.id()).orElseThrow();
                Assertions.assertThat(restored).isEqualTo(initial);
                Assertions.assertThat(fixture.brandRepository.findById(initial.brandId())).isPresent();
                Assertions.assertThat(fixture.categoryRepository.findById(initial.categoryId())).isPresent();
                Assertions.assertThat(fixture.taxClassificationRepository.findById(firstSku.taxClassificationId())).isPresent();
                Assertions.assertThat(fixture.productRepository.existsByBrandIdAndStatus(initial.brandId(), MasterStatus.ACTIVE)).isTrue();
                Assertions.assertThat(fixture.productRepository.existsByCategoryIdAndStatus(initial.categoryId(), MasterStatus.ACTIVE)).isTrue();
                Assertions.assertThat(fixture.productRepository.existsBySkusTaxClassificationIdAndSkusStatus(
                        firstSku.taxClassificationId(), MasterStatus.ACTIVE)).isTrue();
                Assertions.assertThat(fixture.productRepository.existsByBrandIdAndStatus(initial.brandId(), MasterStatus.RETIRED)).isFalse();
                Assertions.assertThat(fixture.productRepository.existsByCategoryIdAndStatus(initial.categoryId(), MasterStatus.RETIRED)).isFalse();
                Assertions.assertThat(fixture.productRepository.existsBySkusTaxClassificationIdAndSkusStatus(
                        firstSku.taxClassificationId(), MasterStatus.RETIRED)).isFalse();

                Sku secondSku = new Sku(UUID.randomUUID(), initial.id(), "SKU-" + UUID.randomUUID(),
                        null, "赤 ", null, firstSku.taxClassificationId(), firstSku.standardPrice(),
                        false, true, MasterStatus.ACTIVE, 0, NOW);
                Product updated = restored.addSku(secondSku, NOW);
                fixture.productRepository.save(updated);

                Product result = fixture.productRepository.findById(initial.id()).orElseThrow();
                Assertions.assertThat(result.version()).isEqualTo(1);
                Assertions.assertThat(result.skus()).containsExactlyInAnyOrder(firstSku, secondSku);
                Assertions.assertThat(result.lookupSku(secondSku.id()).color()).isEqualTo("赤 ");
                Assertions.assertThatThrownBy(() -> fixture.productRepository.save(updated))
                        .isInstanceOf(IllegalStateException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }
    @Test
    @DisplayName("商品名の末尾空白とマイクロ秒の更新時刻を保存し、境界超過を拒否する")
    void preservesNameAndTimestampBoundaries() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        String maximumName = "品".repeat(199) + " ";
        Instant exactTimestamp = NOW.plusNanos(123456000);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Product initial = fixture.registerProduct();
                Product updated = initial.update(maximumName, initial.brandId(), initial.categoryId(), exactTimestamp);
                fixture.productRepository.save(updated);
                Product restored = fixture.productRepository.findById(updated.id()).orElseThrow();

                Assertions.assertThat(restored.name()).isEqualTo(maximumName);
                Assertions.assertThat(restored.updatedAt()).isEqualTo(exactTimestamp);
                Assertions.assertThatThrownBy(() -> restored.update(maximumName + " ", initial.brandId(),
                        initial.categoryId(), exactTimestamp)).isInstanceOf(ConstraintViolationException.class);

                Product subMicrosecond = restored.update("更新", initial.brandId(), initial.categoryId(),
                        exactTimestamp.plusNanos(1));
                Assertions.assertThatThrownBy(() -> fixture.productRepository.save(subMicrosecond))
                        .isInstanceOf(IllegalArgumentException.class);
                Assertions.assertThat(fixture.productRepository.findById(updated.id())).contains(restored);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }
    @Test
    @DisplayName("版0は新規保存のみ、版1以上は既存版更新のみとしてupsertしない")
    void saveDoesNotUpsert() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Product initial = fixture.registerProduct();
                UUID missingProductId = UUID.randomUUID();
                Sku originalSku = initial.skus().getFirst();
                Sku missingSku = new Sku(UUID.randomUUID(), missingProductId, "S-" + missingProductId, null, "青", null,
                        originalSku.taxClassificationId(), originalSku.standardPrice(), true, true, MasterStatus.ACTIVE, 0, NOW);
                Product missing = new Product(missingProductId, "P-" + missingProductId, "不存在商品",
                        initial.brandId(), initial.categoryId(), MasterStatus.ACTIVE, 1, NOW, List.of(missingSku));
                Assertions.assertThatThrownBy(() -> fixture.productRepository.save(missing))
                        .isInstanceOf(IllegalStateException.class);
                Assertions.assertThat(fixture.productRepository.findById(missingProductId)).isEmpty();
                Assertions.assertThatThrownBy(() -> fixture.productRepository.save(initial))
                        .isInstanceOf(DataIntegrityViolationException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }
    @Test
    @DisplayName("実DBで税分類の一意業務コードを変換せず照会し廃止・欠損を区別する")
    void findsTaxClassificationByExactCode() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        String prefix = "T-" + UUID.randomUUID();
        TaxClassification active = new TaxClassification(UUID.randomUUID(), prefix + "-A",
                "税分類", MasterStatus.ACTIVE, 0, NOW);
        TaxClassification another = new TaxClassification(UUID.randomUUID(), prefix + "-a",
                "別の税分類", MasterStatus.ACTIVE, 0, NOW);
        TaxClassification spaced = new TaxClassification(UUID.randomUUID(), prefix + "-A ",
                "税分類末尾空白", MasterStatus.ACTIVE, 0, NOW);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                fixture.taxClassificationRepository.save(active);
                fixture.taxClassificationRepository.save(another);
                fixture.taxClassificationRepository.save(spaced);
                TaxClassification retired = active.retire(NOW.plusSeconds(1));
                fixture.taxClassificationRepository.save(retired);

                Assertions.assertThat(fixture.taxClassificationRepository.findByCode(active.code())).contains(retired);
                Assertions.assertThat(fixture.taxClassificationRepository.findByCode(another.code())).contains(another);
                Assertions.assertThat(fixture.taxClassificationRepository.findByCode(spaced.code())).contains(spaced);
                Assertions.assertThat(fixture.taxClassificationRepository.findByCode(prefix)).isEmpty();
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }
    @Test
    @DisplayName("実DBでブランドの一意業務コードを変換せず照会し廃止・欠損を区別する")
    void findsBrandByExactCode() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        String prefix = "B-" + UUID.randomUUID();
        Brand active = new Brand(UUID.randomUUID(), prefix + "-A",
                "ブランド", MasterStatus.ACTIVE, 0, NOW);
        Brand another = new Brand(UUID.randomUUID(), prefix + "-a",
                "別のブランド", MasterStatus.ACTIVE, 0, NOW);
        Brand spaced = new Brand(UUID.randomUUID(), prefix + "-A ",
                "ブランド末尾空白", MasterStatus.ACTIVE, 0, NOW);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                fixture.brandRepository.save(active);
                fixture.brandRepository.save(another);
                fixture.brandRepository.save(spaced);
                Brand retired = active.retire(NOW.plusSeconds(1));
                fixture.brandRepository.save(retired);

                Assertions.assertThat(fixture.brandRepository.findByCode(active.code())).contains(retired);
                Assertions.assertThat(fixture.brandRepository.findByCode(another.code())).contains(another);
                Assertions.assertThat(fixture.brandRepository.findByCode(spaced.code())).contains(spaced);
                Assertions.assertThat(fixture.brandRepository.findByCode(prefix)).isEmpty();
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }


    @Test
    @DisplayName("税分類検索はコード完全一致と状態を絞り、空ページに総件数を保持する")
    void searchesTaxClassificationPage() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        String code = UUID.randomUUID().toString();
        TaxClassification classification = new TaxClassification(UUID.randomUUID(), code, "税分類",
                MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            fixture.taxClassificationRepository.save(classification);
            Page<TaxClassification> result = fixture.taxClassificationRepository.findByCodeAndStatus(
                    code, MasterStatus.ACTIVE, PageRequest.of(0, 1));
            Assertions.assertThat(result.getContent()).containsExactly(classification);
            Assertions.assertThat(result.getTotalElements()).isEqualTo(1);
            Page<TaxClassification> beyond = fixture.taxClassificationRepository.findByCodeAndStatus(
                    code, MasterStatus.ACTIVE, PageRequest.of(1, 1));
            Assertions.assertThat(beyond.getContent()).isEmpty();
            Assertions.assertThat(beyond.getTotalElements()).isEqualTo(1);
            Assertions.assertThat(fixture.taxClassificationRepository.findByCodeAndStatus(
                    code, MasterStatus.RETIRED, PageRequest.of(0, 1)).getTotalElements()).isZero();
        });
    }
}
