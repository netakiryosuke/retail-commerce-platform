package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcPointMutationRepositoryTest {
    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final PointAccountRepository accountRepository = Mockito.mock(PointAccountRepository.class);
    private final JdbcPointMutationRepository repository = new JdbcPointMutationRepository(jdbcClient, accountRepository);
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("初回付与の操作・期限・履歴と期待版を束縛する")
    void insertsFirstEarn() {
        // Given
        PointMutationRecord record = earned(PointAccount.empty(memberId));
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.empty());
        Mockito.when(accountRepository.findById(memberId)).thenReturn(Optional.of(record.mutation().account()));
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        repository.save(record);
        // Then
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_accounts"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_operations"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_validity_periods"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_transactions"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("AND version = :expectedVersion"));
        Mockito.verify(statement, Mockito.times(2)).param("operationKey", record.operationKey());
        Mockito.verify(statement).param("accountVersionBefore", 0L);
        Mockito.verify(statement).param("accountVersionAfter", 1L);
        Mockito.verify(statement).param("sequence", 1);
        Mockito.verify(statement).param("expectedVersion", 0L);
        Mockito.verify(statement, Mockito.times(5)).update();
        Mockito.verify(accountRepository).findById(memberId);
    }

    @Test
    @DisplayName("期限世代が変わらない当日付与は期限行を更新しない")
    void unchangedPeriodIsNotWritten() {
        // Given
        PointAccount before = PointAccount.empty(memberId).earn(10, NOW).account();
        PointMutationRecord record = earned(before);
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.of(before));
        Mockito.when(accountRepository.findById(memberId)).thenReturn(Optional.of(record.mutation().account()));
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        repository.save(record);
        // Then
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("point.point_validity_periods"));
        Mockito.verify(statement).param("expectedVersion", before.version());
        Mockito.verify(statement, Mockito.times(3)).update();
    }

    @Test
    @DisplayName("口座スナップショットが異なればSQL書込み前に拒否する")
    void rejectsStaleAccount() {
        // Given
        PointMutationRecord record = earned(PointAccount.empty(memberId));
        PointAccount current = PointAccount.empty(memberId).earn(5, NOW).account();
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.of(current));
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(record))
                .isInstanceOf(IllegalStateException.class).hasMessage("Point account snapshot conflict");
        Mockito.verifyNoInteractions(jdbcClient);
    }

    @Test
    @DisplayName("口座挿入が一行でなければ後続書込みを行わない")
    void rejectsUnexpectedRowCount() {
        // Given
        PointMutationRecord record = earned(PointAccount.empty(memberId));
        Mockito.when(accountRepository.findByIdForUpdate(memberId)).thenReturn(Optional.empty());
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(record))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected point persistence row count");
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_accounts"));
        Mockito.verifyNoMoreInteractions(jdbcClient);
        Mockito.verify(statement).update();
    }

    private static PointMutationRecord earned(PointAccount before) {
        PointMutation mutation = before.earn(10, NOW);
        return new PointMutationRecord(mutation, "operation", PointOperationKind.ORDER_SHIPPED, "business",
                UUID.randomUUID(), 2, "a".repeat(64), "result", "actor", "reason", NOW,
                List.of(UUID.fromString("0195f8ab-1234-7000-8000-000000000001")));
    }
}
