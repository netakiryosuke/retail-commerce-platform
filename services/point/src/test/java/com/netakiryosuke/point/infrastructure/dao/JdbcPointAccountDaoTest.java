package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcPointAccountDaoTest {
    private final UUID memberId = UUID.randomUUID();
    private final UUID reservationId = UUID.randomUUID();
    private final UUID checkoutId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();
    private final OffsetDateTime openedAt = OffsetDateTime.parse("2027-01-01T09:00:00+09:00");
    private final OffsetDateTime reservedAt = openedAt.plusSeconds(1);
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.MappedQuerySpec<PointAccountRow> query = Mockito.mock();
    private final JdbcPointAccountDao dao = new JdbcPointAccountDao(jdbcClient);

    @Test
    @DisplayName("口座行がなければ空のインフラ行リストを返す")
    void returnsEmptyRows() {
        // Given
        stubQuery(List.of());

        // When
        List<PointAccountRow> rows = dao.selectById(memberId);

        // Then
        Assertions.assertThat(rows).isEmpty();
        Mockito.verify(statement).param("memberId", memberId);
        Mockito.verify(jdbcClient).sql(Mockito.contains("WHERE point_accounts.member_id = :memberId"));
        Mockito.verify(query).list();
    }

    @Test
    @DisplayName("単一SQLの期限行と予約行を順序・null・付与根拠を保持したインフラDTOとして返す")
    void mapsOrderedRelatedRows() throws SQLException {
        // Given
        ResultSet period = accountRow();
        Mockito.when(period.getObject("period_epoch", Long.class)).thenReturn(1L);
        Mockito.when(period.getObject("last_earned_on", LocalDate.class)).thenReturn(LocalDate.of(2027, 1, 1));
        Mockito.when(period.getObject("valid_through", LocalDate.class)).thenReturn(LocalDate.of(2028, 1, 1));
        Mockito.when(period.getObject("opened_at", OffsetDateTime.class)).thenReturn(openedAt);
        Mockito.when(period.getObject("first_earned_at", OffsetDateTime.class)).thenReturn(openedAt);
        Mockito.when(period.getLong("first_earned_points")).thenReturn(100L);
        Mockito.when(period.getString("first_earn_operation_kind")).thenReturn("OrderShipped");
        Mockito.when(period.getObject("first_earn_version", Long.class)).thenReturn(1L);
        Mockito.when(period.getObject("first_earn_completed_at", OffsetDateTime.class)).thenReturn(openedAt.plusSeconds(1));
        ResultSet reservation = accountRow();
        Mockito.when(reservation.getObject("reservation_id", UUID.class)).thenReturn(reservationId);
        Mockito.when(reservation.getObject("reservation_member_id", UUID.class)).thenReturn(memberId);
        Mockito.when(reservation.getString("reservation_key")).thenReturn("fixture-key");
        Mockito.when(reservation.getObject("checkout_id", UUID.class)).thenReturn(checkoutId);
        Mockito.when(reservation.getObject("attempt_id", UUID.class)).thenReturn(attemptId);
        Mockito.when(reservation.getLong("amount")).thenReturn(80L);
        Mockito.when(reservation.getLong("protected_principal")).thenReturn(80L);
        Mockito.when(reservation.getObject("reserved_at", OffsetDateTime.class)).thenReturn(reservedAt);
        Mockito.when(reservation.getLong("reservation_epoch")).thenReturn(1L);
        Mockito.when(reservation.getString("reservation_state")).thenReturn("HELD");
        stubQuery(List.of(period, reservation));

        // When
        List<PointAccountRow> rows = dao.selectById(memberId);

        // Then
        PointAccountRow expectedPeriod = new PointAccountRow(memberId, 100, 80, 20, 0, "ACTIVE", 2, 1L, false,
                1L, LocalDate.of(2027, 1, 1), LocalDate.of(2028, 1, 1), null, openedAt, openedAt,
                100, "OrderShipped", 1L, openedAt.plusSeconds(1), null, null, null, null, null, null,
                0, 0, null, 0, null, 0);
        PointAccountRow expectedReservation = new PointAccountRow(memberId, 100, 80, 20, 0, "ACTIVE", 2, 1L, false,
                null, null, null, null, null, null, 0, null, null, null,
                reservationId, memberId, "fixture-key", checkoutId, attemptId, null, 80, 80, reservedAt, 1, "HELD", 0);
        Assertions.assertThat(rows).containsExactly(expectedPeriod, expectedReservation);
        Assertions.assertThat(rows.getLast().toString()).isEqualTo("PointAccountRow[redacted]");
        Mockito.verify(jdbcClient).sql(Mockito.contains("WITH related_rows AS"));
        Mockito.verify(query).list();
        Mockito.verifyNoMoreInteractions(jdbcClient);
    }

    private void stubQuery(List<ResultSet> resultSets) {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<PointAccountRow>>any())).thenAnswer(invocation -> {
            RowMapper<PointAccountRow> mapper = invocation.getArgument(0);
            Mockito.when(query.list()).thenAnswer(ignored -> {
                List<PointAccountRow> mapped = new ArrayList<>();
                for (int index = 0; index < resultSets.size(); index++) {
                    mapped.add(mapper.mapRow(resultSets.get(index), index));
                }
                return mapped;
            });
            return query;
        });
    }

    private ResultSet accountRow() throws SQLException {
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getObject("member_id", UUID.class)).thenReturn(memberId);
        Mockito.when(row.getLong("balance")).thenReturn(100L);
        Mockito.when(row.getLong("reserved")).thenReturn(80L);
        Mockito.when(row.getLong("available_principal")).thenReturn(20L);
        Mockito.when(row.getString("state")).thenReturn("ACTIVE");
        Mockito.when(row.getLong("version")).thenReturn(2L);
        Mockito.when(row.getObject("current_epoch", Long.class)).thenReturn(1L);
        return row;
    }
}
