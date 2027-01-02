package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.service.ProductCategoryDomainService;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcProductCategoryRepositoryIntegrationTest {
    @Test
    @DisplayName("分類階層の直列化にはREAD COMMITTEDを必須とする")
    void rejectsRepeatableReadHierarchyLock() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        TransactionTemplate repeatableRead = new TransactionTemplate(
                fixture.transactionTemplate.getTransactionManager());
        repeatableRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        // When・Then
        Assertions.assertThatThrownBy(() -> repeatableRead.execute(status ->
                fixture.categoryRepository.findAllByOrderByIdAscForUpdate()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ロック下で復元した親子関係から子への付け替えを拒否する")
    void detectsCycleInLockedHierarchy() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        ProductCategoryDomainService service = new ProductCategoryDomainService();
        UUID rootId = UUID.randomUUID();
        UUID childId = UUID.randomUUID();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            fixture.categoryRepository.findAllByOrderByIdAscForUpdate();
            ProductCategory root = fixture.categoryRepository.save(new ProductCategory(
                    rootId, rootId.toString(), "親", null, MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW));
            fixture.categoryRepository.save(new ProductCategory(
                    childId, childId.toString(), "子", rootId, MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW));

            List<ProductCategory> hierarchy = fixture.categoryRepository.findAllByOrderByIdAscForUpdate();
            ProductCategory moved = root.update("親", childId, ProductPersistenceFixture.NOW);

            Assertions.assertThatThrownBy(() -> service.requireValidParent(moved, hierarchy))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Category cannot be moved under its descendant");
        });
    }
    @Test
    @DisplayName("共通分類の一意コードで親子関係と廃止状態を変換せず取得する")
    void findsCategoryByExactCode() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        String prefix = "C-" + UUID.randomUUID();
        ProductCategory root = new ProductCategory(UUID.randomUUID(), prefix + "-A",
                "親", null, MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);
        ProductCategory child = new ProductCategory(UUID.randomUUID(), prefix + "-a",
                "子", root.id(), MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);
        ProductCategory spaced = new ProductCategory(UUID.randomUUID(), prefix + "-A ",
                "別の子", root.id(), MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                fixture.categoryRepository.save(root);
                fixture.categoryRepository.save(child);
                fixture.categoryRepository.save(spaced);
                ProductCategory retired = child.retire(ProductPersistenceFixture.NOW.plusSeconds(1));
                fixture.categoryRepository.save(retired);

                Assertions.assertThat(fixture.categoryRepository.findByCode(root.code())).contains(root);
                Assertions.assertThat(fixture.categoryRepository.findByCode(child.code())).contains(retired);
                Assertions.assertThat(fixture.categoryRepository.findByCode(spaced.code())).contains(spaced);
                Assertions.assertThat(fixture.categoryRepository.findByCode(prefix)).isEmpty();
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }


    @Test
    @DisplayName("分類検索は親・名前の文字列・状態を絞り、空のページにも総件数を保持する")
    void searchesCategoryPage() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        UUID parentId = UUID.randomUUID();
        String prefix = UUID.randomUUID().toString();
        ProductCategory parent = new ProductCategory(parentId, prefix + "-P", "親", null,
                MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);
        ProductCategory first = new ProductCategory(UUID.randomUUID(), prefix + "-A", "A%分類", parentId,
                MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);
        ProductCategory second = new ProductCategory(UUID.randomUUID(), prefix + "-B", "B%分類", parentId,
                MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);
        ProductCategory unmatched = new ProductCategory(UUID.randomUUID(), prefix + "-C", "他分類", parentId,
                MasterStatus.ACTIVE, 0, ProductPersistenceFixture.NOW);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            fixture.categoryRepository.save(parent);
            fixture.categoryRepository.save(first);
            fixture.categoryRepository.save(second);
            fixture.categoryRepository.save(unmatched);
            Page<ProductCategory> page = fixture.categoryRepository.findByCodeAndNameContainingAndParentIdAndStatus(
                    null, "%", parentId, MasterStatus.ACTIVE, PageRequest.of(0, 1));
            Assertions.assertThat(page.getContent()).containsExactly(first);
            Assertions.assertThat(page.getTotalElements()).isEqualTo(2);
            Page<ProductCategory> beyond = fixture.categoryRepository.findByCodeAndNameContainingAndParentIdAndStatus(
                    null, "%", parentId, MasterStatus.ACTIVE, PageRequest.of(2, 1));
            Assertions.assertThat(beyond.getContent()).isEmpty();
            Assertions.assertThat(beyond.getTotalElements()).isEqualTo(2);
        });
    }
}
