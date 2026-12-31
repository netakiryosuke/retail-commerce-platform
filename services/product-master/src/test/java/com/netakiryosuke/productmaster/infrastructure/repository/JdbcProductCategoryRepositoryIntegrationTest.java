package com.netakiryosuke.productmaster.infrastructure.repository;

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
}
