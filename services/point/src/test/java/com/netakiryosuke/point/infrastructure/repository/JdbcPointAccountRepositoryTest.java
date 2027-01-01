package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.infrastructure.dao.JdbcPointAccountDao;
import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcPointAccountRepositoryTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcPointAccountDao pointAccountDao = Mockito.mock(JdbcPointAccountDao.class);
    private final JdbcPointAccountRepository repository = new JdbcPointAccountRepository(jdbcClient, pointAccountDao);
    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("口座行が存在しない場合は空を返す")
    void missingAccount() {
        // Given
        Mockito.when(pointAccountDao.selectById(memberId)).thenReturn(List.of());
        // When
        Optional<PointAccount> account = repository.findById(memberId);
        // Then
        Assertions.assertThat(account).isEmpty();
        Mockito.verify(pointAccountDao).selectById(memberId);
        Mockito.verifyNoInteractions(jdbcClient);
    }

    @Test
    @DisplayName("履歴のないゼロ口座を復元する")
    void rehydrateEmptyAccount() {
        // Given
        Mockito.when(pointAccountDao.selectById(memberId)).thenReturn(List.of(emptyRow(0)));
        // When
        Optional<PointAccount> account = repository.findById(memberId);
        // Then
        Assertions.assertThat(account).contains(PointAccount.empty(memberId));
        Mockito.verify(pointAccountDao).selectById(memberId);
        Mockito.verifyNoInteractions(jdbcClient);
    }

    @Test
    @DisplayName("保存残高が集約不変条件と不一致なら通常照会でも復元しない")
    void rejectsLedgerMismatch() {
        // Given
        Mockito.when(pointAccountDao.selectById(memberId)).thenReturn(List.of(emptyRow(1)));
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findById(memberId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored point account is invalid");
    }

    @Test
    @DisplayName("原資履歴を持たない予約行を正常な空口座として復元しない")
    void rejectsReservationWithoutHistory() throws Exception {
        // Given
        ResultSet rows = emptyAccountRows();
        Mockito.when(rows.getLong("reservation_count")).thenReturn(1L);
        stubAccountRows(rows);
        JdbcClient.MappedQuerySpec<UUID> query = Mockito.mock();
        Mockito.when(statement.query(UUID.class)).thenReturn(query);
        Mockito.when(query.list()).thenReturn(List.of(memberId));
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findByIdForUpdate(memberId))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ロック対象がなければ後続復元を呼ばない")
    void missingLockedAccount() {
        // Given
        JdbcClient.MappedQuerySpec<UUID> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(UUID.class)).thenReturn(query);
        Mockito.when(query.list()).thenReturn(List.of());
        // When
        Optional<PointAccount> account = repository.findByIdForUpdate(memberId);
        // Then
        Assertions.assertThat(account).isEmpty();
        Mockito.verify(jdbcClient).sql(Mockito.contains("FOR UPDATE"));
        Mockito.verify(statement).param("memberId", memberId);
        Mockito.verifyNoMoreInteractions(jdbcClient);
        Mockito.verifyNoInteractions(pointAccountDao);
    }

    private PointAccountRow emptyRow(long balance) {
        return new PointAccountRow(memberId, balance, 0, 0, 0, "ACTIVE", 0, null, false,
                null, null, null, null, null, null, 0, null, null, null,
                null, null, null, null, null, null, 0, 0, null, 0, null, 0);
    }

    private void stubAccountRows(ResultSet rows) {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<ResultSetExtractor<Optional<PointAccount>>>any()))
                .thenAnswer(invocation -> {
                    ResultSetExtractor<Optional<PointAccount>> extractor = invocation.getArgument(0);
                    return extractor.extractData(rows);
                });
    }

    private ResultSet emptyAccountRows() throws Exception {
        ResultSet rows = Mockito.mock(ResultSet.class);
        Mockito.when(rows.next()).thenReturn(true, false);
        Mockito.when(rows.getObject("member_id", UUID.class)).thenReturn(memberId);
        Mockito.when(rows.getString("state")).thenReturn("ACTIVE");
        return rows;
    }
}
