package com.netakiryosuke.productmaster.infrastructure.repository;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class ProductPersistenceFixtureIntegrationTest {
    @Test
    @DisplayName("使い捨てDBの識別マーカーがなければ接続前に拒否する")
    void rejectsMissingMarker() {
        // Given
        String missingMarker = null;

        // When・Then
        Assertions.assertThatThrownBy(() -> new ProductPersistenceFixture(missingMarker))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("使い捨てDBの識別マーカーが一致しなければ接続を拒否する")
    void rejectsWrongMarker() {
        // Given
        String actualMarker = System.getenv("PRODUCT_MASTER_JDBC_TEST_MARKER");
        String wrongMarker = (actualMarker.startsWith("0") ? "1" : "0") + actualMarker.substring(1);

        // When・Then
        Assertions.assertThatThrownBy(() -> new ProductPersistenceFixture(wrongMarker))
                .isInstanceOf(CannotGetJdbcConnectionException.class);
    }
}
