package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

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

                Sku secondSku = new Sku(UUID.randomUUID(), initial.id(), "SKU-" + UUID.randomUUID(),
                        null, "赤 ", null, firstSku.taxClassificationId(), firstSku.standardPrice(),
                        false, true, MasterStatus.ACTIVE, 0, NOW);
                Product updated = restored.addSku(secondSku, NOW);
                fixture.productRepository.update(updated, restored.version());

                Product result = fixture.productRepository.findById(initial.id()).orElseThrow();
                Assertions.assertThat(result.version()).isEqualTo(1);
                Assertions.assertThat(result.skus()).containsExactlyInAnyOrder(firstSku, secondSku);
                Assertions.assertThat(result.lookupSku(secondSku.id()).color()).isEqualTo("赤 ");
                Assertions.assertThatThrownBy(() -> fixture.productRepository.update(updated, 0))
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
                fixture.productRepository.update(updated, initial.version());
                Product restored = fixture.productRepository.findById(updated.id()).orElseThrow();

                Assertions.assertThat(restored.name()).isEqualTo(maximumName);
                Assertions.assertThat(restored.updatedAt()).isEqualTo(exactTimestamp);
                Assertions.assertThatThrownBy(() -> restored.update(maximumName + " ", initial.brandId(),
                        initial.categoryId(), exactTimestamp)).isInstanceOf(ConstraintViolationException.class);

                Product subMicrosecond = restored.update("更新", initial.brandId(), initial.categoryId(),
                        exactTimestamp.plusNanos(1));
                Assertions.assertThatThrownBy(() -> fixture.productRepository.update(subMicrosecond, restored.version()))
                        .isInstanceOf(IllegalArgumentException.class);
                Assertions.assertThat(fixture.productRepository.findById(updated.id())).contains(restored);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }
}
