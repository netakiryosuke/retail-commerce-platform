package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.service.ProductCategoryDomainService;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
}
