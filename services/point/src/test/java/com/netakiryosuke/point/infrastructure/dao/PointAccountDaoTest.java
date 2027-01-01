package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.infrastructure.dto.PointAccountHistoryRow;
import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.simple.JdbcClient;

class PointAccountDaoTest {
    private final UUID memberId = UUID.randomUUID();
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.MappedQuerySpec<PointAccountRow> query = Mockito.mock();
    private final PointAccountDao dao = new PointAccountDao(jdbcClient);

    @Test
    @DisplayName("口座行がなければクラスマッピングの空リストをそのまま返す")
    void returnsEmptyRows() {
        // Given
        stubQuery(List.of());

        // When
        List<PointAccountRow> rows = dao.selectById(memberId);

        // Then
        Assertions.assertThat(rows).isEmpty();
        Mockito.verify(statement).param("memberId", memberId);
        Mockito.verify(jdbcClient).sql(Mockito.contains("WHERE point_accounts.member_id = :memberId"));
        Mockito.verify(statement).query(PointAccountRow.class);
        Mockito.verify(query).list();
    }

    @Test
    @DisplayName("クラスマッピング結果の期限行と予約行の順序・null・ゼロ値を保持する")
    void returnsOrderedRelatedRows() {
        // Given
        OffsetDateTime openedAt = OffsetDateTime.parse("2027-01-01T09:00:00+09:00");
        PointAccountRow period = new PointAccountRow(memberId, 100, 80, 20, 0, "ACTIVE", 2, 1L, false,
                1L, LocalDate.of(2027, 1, 1), LocalDate.of(2028, 1, 1), null, openedAt, openedAt,
                100L, "OrderShipped", 1L, openedAt.plusSeconds(1), null, null, null, null, null, null,
                null, null, null, null, null, null);
        PointAccountRow reservation = new PointAccountRow(memberId, 100, 80, 20, 0, "ACTIVE", 2, 1L, false,
                null, null, null, null, null, null, null, null, null, null,
                UUID.randomUUID(), memberId, "fixture-key", UUID.randomUUID(), UUID.randomUUID(), null,
                80L, 80L, openedAt.plusSeconds(1), 1L, "HELD", 0L);
        stubQuery(List.of(period, reservation));

        // When
        List<PointAccountRow> rows = dao.selectById(memberId);

        // Then
        Assertions.assertThat(rows).containsExactly(period, reservation);
        Assertions.assertThat(rows.getLast().toString()).isEqualTo("PointAccountRow[redacted]");
        Mockito.verify(jdbcClient).sql(Mockito.contains("WITH related_rows AS"));
        Mockito.verify(statement).query(PointAccountRow.class);
        Mockito.verify(query).list();
        Mockito.verifyNoMoreInteractions(jdbcClient);
    }

    @Test
    @DisplayName("指定口座行のみをロックしUUIDを返す")
    void locksAccountId() {
        // Given
        JdbcClient.MappedQuerySpec<UUID> idQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(UUID.class)).thenReturn(idQuery);
        Mockito.when(idQuery.optional()).thenReturn(Optional.of(memberId));

        // When
        Optional<UUID> locked = dao.lockById(memberId);

        // Then
        Assertions.assertThat(locked).contains(memberId);
        Mockito.verify(jdbcClient).sql(Mockito.contains("FOR UPDATE"));
        Mockito.verify(statement).param("memberId", memberId);
        Mockito.verify(idQuery).optional();
    }

    @Test
    @DisplayName("口座履歴は因果順のSQLでインフラクラスにマッピングする")
    void selectsHistoryRows() {
        // Given
        JdbcClient.MappedQuerySpec<PointAccountHistoryRow> historyQuery = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(PointAccountHistoryRow.class)).thenReturn(historyQuery);
        Mockito.when(historyQuery.list()).thenReturn(List.of());

        // When
        List<PointAccountHistoryRow> rows = dao.selectHistoryById(memberId);

        // Then
        Assertions.assertThat(rows).isEmpty();
        Mockito.verify(jdbcClient).sql(Mockito.contains("ORDER BY point_operations.account_version_after"));
        Mockito.verify(statement).param("memberId", memberId);
        Mockito.verify(statement).query(PointAccountHistoryRow.class);
        Mockito.verify(historyQuery).list();
    }

    private void stubQuery(List<PointAccountRow> rows) {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(PointAccountRow.class)).thenReturn(query);
        Mockito.when(query.list()).thenReturn(rows);
    }
}
