package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MutationScope;
import java.sql.Connection;
import java.time.Instant;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class JdbcMutationRecordStoreTest {
    private final DataSource dataSource = Mockito.mock(DataSource.class);
    private final JdbcMutationRecordStore mutationRecordStore = new JdbcMutationRecordStore(dataSource);
    private final MutationScope scope = new MutationScope("a".repeat(64), "createProduct", "b".repeat(64));

    @Test
    @DisplayName("トランザクション外ではSQLを実行しない")
    void rejectsNoTransaction() {
        // Given
        Instant expiresAt = Instant.parse("2027-04-01T00:00:00Z");

        // When・Then
        Assertions.assertThatThrownBy(() -> mutationRecordStore.finalizeExpiry(scope, expiresAt))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(dataSource);
    }

    @Test
    @DisplayName("別データソースだけのトランザクションを拒否する")
    void rejectsDifferentDataSource() {
        // Given
        DataSource otherDataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.bindResource(otherDataSource, new ConnectionHolder(connection));

        // When・Then
        try {
            Assertions.assertThatThrownBy(() -> mutationRecordStore.lookupForUpdate(scope))
                    .isInstanceOf(IllegalStateException.class);
            Mockito.verifyNoInteractions(dataSource);
        } finally {
            TransactionSynchronizationManager.unbindResource(otherDataSource);
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    @DisplayName("自動コミットまたはREAD COMMITTED以外ではロック用SQLを実行しない")
    void rejectsWrongTransaction() throws Exception {
        // Given
        Connection connection = Mockito.mock(Connection.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.bindResource(dataSource, new ConnectionHolder(connection));
        Mockito.when(connection.getAutoCommit()).thenReturn(true, false);
        Mockito.when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_SERIALIZABLE);

        // When・Then
        try {
            Assertions.assertThatThrownBy(() -> mutationRecordStore.lookupForUpdate(scope))
                    .isInstanceOf(IllegalStateException.class);
            Assertions.assertThatThrownBy(() -> mutationRecordStore.lookupForUpdate(scope))
                    .isInstanceOf(IllegalStateException.class);
            Mockito.verify(connection, Mockito.never()).prepareStatement(Mockito.anyString());
        } finally {
            TransactionSynchronizationManager.unbindResource(dataSource);
            TransactionSynchronizationManager.clear();
        }
    }
}
