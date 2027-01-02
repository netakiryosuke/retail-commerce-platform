package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.support.PointMutationTestData;
import java.sql.Types;
import java.time.ZoneOffset;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.simple.JdbcClient;

class PointMutationDaoTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final PointMutationDao pointMutationDao = new PointMutationDao(jdbcClient);
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("初回付与の操作・期限・履歴と期待版を束縛する")
    void insertsFirstEarn() {
        // Given
        PointMutationRecord record = PointMutationTestData.earned(PointAccount.empty(memberId));
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        pointMutationDao.insertAccount(record.mutation().before());
        pointMutationDao.insertOperation(record);
        pointMutationDao.insertPeriod(memberId, record.mutation().account().validityPeriods().getFirst());
        pointMutationDao.insertTransaction(record, 0);
        pointMutationDao.updateAccount(record.mutation().account(), 0);
        // Then
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_accounts"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_operations"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_validity_periods"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_transactions"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("AND version = :expectedVersion"));
        Mockito.verify(statement, Mockito.times(2)).param("operationKey", record.operationKey());
        Mockito.verify(statement).param("accountVersionBefore", 0L);
        Mockito.verify(statement).param("accountVersionAfter", 1L);
        Mockito.verify(statement).param("operationOccurredAt", record.mutation().ledger().getLast().occurredAt().atOffset(ZoneOffset.UTC));
        Mockito.verify(statement).param("targetReservationId", null, Types.OTHER);
        Mockito.verify(statement).param("sequence", 1);
        Mockito.verify(statement).param("expectedVersion", 0L);
        Mockito.verify(statement, Mockito.times(5)).update();
    }

    @Test
    @DisplayName("口座挿入が一行でなければ拒否する")
    void rejectsUnexpectedRowCount() {
        // Given
        PointMutationRecord record = PointMutationTestData.earned(PointAccount.empty(memberId));
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When・Then
        Assertions.assertThatThrownBy(() -> pointMutationDao.insertAccount(record.mutation().before()))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected point persistence row count");
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO point.point_accounts"));
        Mockito.verifyNoMoreInteractions(jdbcClient);
        Mockito.verify(statement).update();
    }

    @Test
    @DisplayName("期限更新は未閉鎖の世代に限定しNULLを日時型で束縛する")
    void updatesOpenPeriod() {
        // Given
        PointValidityPeriod period = PointMutationTestData.earned(PointAccount.empty(memberId))
                .mutation().account().validityPeriods().getFirst();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        pointMutationDao.updatePeriod(memberId, period);
        // Then
        Mockito.verify(jdbcClient).sql(Mockito.contains("AND closed_at IS NULL"));
        Mockito.verify(statement).param("memberId", memberId);
        Mockito.verify(statement).param("epoch", period.epoch());
        Mockito.verify(statement).param("lastEarnedOn", period.lastEarnedOn());
        Mockito.verify(statement).param("validThrough", period.validThrough());
        Mockito.verify(statement).param("closedAt", null, Types.TIMESTAMP_WITH_TIMEZONE);
        Mockito.verify(statement).update();
    }
}
