package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcBrandRepositoryIntegrationTest {
    @Test
    @DisplayName("任意条件・名称のリテラル検索・固定順でブランドを復元し空ページにも総件数を保持する")
    void searchesBrandsInPostgresql() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        JdbcBrandRepository repository = fixture.brandRepository;
        String prefix = UUID.randomUUID().toString();
        Brand first = new Brand(UUID.randomUUID(), prefix + "-A", prefix + " 日本%_語", MasterStatus.ACTIVE,
                0, ProductPersistenceFixture.NOW);
        Brand second = new Brand(UUID.randomUUID(), prefix + "-B", prefix + " 日本%_語", MasterStatus.ACTIVE,
                0, ProductPersistenceFixture.NOW);
        Brand other = new Brand(UUID.randomUUID(), prefix + "-C", prefix + " 日本語", MasterStatus.ACTIVE,
                0, ProductPersistenceFixture.NOW);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                long previousTotal = repository.findByCodeAndNameContainingAndStatus(null, null, null,
                        PageRequest.of(0, 100)).getTotalElements();
                repository.save(second);
                repository.save(other);
                repository.save(first);
                Brand retired = second.retire(ProductPersistenceFixture.NOW.plusSeconds(1));
                repository.save(retired);

                Page<Brand> firstPage = repository.findByCodeAndNameContainingAndStatus(null, prefix, null,
                        PageRequest.of(0, 2));
                Assertions.assertThat(firstPage.getContent()).containsExactly(first, retired);
                Assertions.assertThat(firstPage.getTotalElements()).isEqualTo(3);
                Assertions.assertThat(firstPage.getTotalPages()).isEqualTo(2);
                Page<Brand> laterPage = repository.findByCodeAndNameContainingAndStatus(null, prefix, null,
                        PageRequest.of(1, 2));
                Assertions.assertThat(laterPage.getContent()).containsExactly(other);
                Assertions.assertThat(laterPage.getTotalElements()).isEqualTo(3);
                Page<Brand> outsidePage = repository.findByCodeAndNameContainingAndStatus(null, prefix, null,
                        PageRequest.of(2, 2));
                Assertions.assertThat(outsidePage.getContent()).isEmpty();
                Assertions.assertThat(outsidePage.getTotalElements()).isEqualTo(3);

                Assertions.assertThat(repository.findByCodeAndNameContainingAndStatus(first.code(), null, null,
                        PageRequest.of(0, 1)).getContent()).containsExactly(first);
                Assertions.assertThat(repository.findByCodeAndNameContainingAndStatus(null, prefix + " 日本%_", null,
                        PageRequest.of(0, 10)).getContent()).containsExactly(first, retired);
                Assertions.assertThat(repository.findByCodeAndNameContainingAndStatus(null, prefix, MasterStatus.RETIRED,
                        PageRequest.of(0, 10)).getContent()).containsExactly(retired);
                Assertions.assertThat(repository.findByCodeAndNameContainingAndStatus(first.code(), prefix, MasterStatus.RETIRED,
                        PageRequest.of(0, 10)).getTotalElements()).isZero();
                Assertions.assertThat(repository.findByCodeAndNameContainingAndStatus(prefix, null, null,
                        PageRequest.of(0, 1)).getTotalElements()).isZero();
                Assertions.assertThat(repository.findByCodeAndNameContainingAndStatus(null, null, null,
                        PageRequest.of(0, 100)).getTotalElements()).isEqualTo(previousTotal + 3);
                Assertions.assertThat(repository.findById(retired.id())).contains(retired);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }
}
