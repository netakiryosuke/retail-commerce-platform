package com.netakiryosuke.ec.infrastructure.dao;

import com.netakiryosuke.ec.domain.entity.MemberTradeGate;
import com.netakiryosuke.ec.domain.valueobject.MemberTradeGateState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class MemberTradeGateDaoTest {
    private final UUID memberId = UUID.randomUUID();
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class);
    private final JdbcClient.MappedQuerySpec<MemberTradeGate> query = Mockito.mock();
    private final MemberTradeGateDao memberTradeGateDao = new MemberTradeGateDao(jdbcClient);

    @Test
    @DisplayName("会員取引受付行の全属性を復元し通常照会ではロックしない")
    void restoresGate() throws SQLException {
        // Given
        UUID closureId = UUID.randomUUID();
        stubRow("PREPARED", closureId, 4);

        // When
        Optional<MemberTradeGate> result = memberTradeGateDao.selectById(memberId);

        // Then
        Assertions.assertThat(result).contains(new MemberTradeGate(memberId,
                MemberTradeGateState.PREPARED, closureId, 4));
        Mockito.verify(statement).param("memberId", memberId);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        Mockito.verify(jdbcClient).sql(sql.capture());
        Assertions.assertThat(sql.getValue()).contains("FROM ec.member_trade_gates", "WHERE member_id = :memberId")
                .doesNotContain("FOR UPDATE");
    }

    @Test
    @DisplayName("排他照会は対象会員行のFOR UPDATEを発行しnullable閉鎖IDを復元する")
    void locksGate() throws SQLException {
        // Given
        stubRow("ACTIVE", null, 0);

        // When
        Optional<MemberTradeGate> result = memberTradeGateDao.selectByIdForUpdate(memberId);

        // Then
        Assertions.assertThat(result).contains(new MemberTradeGate(memberId,
                MemberTradeGateState.ACTIVE, null, 0));
        Mockito.verify(statement).param("memberId", memberId);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        Mockito.verify(jdbcClient).sql(sql.capture());
        Assertions.assertThat(sql.getValue()).contains("FROM ec.member_trade_gates", "WHERE member_id = :memberId",
                "FOR UPDATE");
    }

    @Test
    @DisplayName("存在しない会員の取引受付行は空を返す")
    void missingGateIsEmpty() {
        // Given
        stubStatement();
        Mockito.when(statement.query(Mockito.<RowMapper<MemberTradeGate>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());

        // When
        Optional<MemberTradeGate> result = memberTradeGateDao.selectByIdForUpdate(memberId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(statement).param("memberId", memberId);
    }

    @Test
    @DisplayName("不明な保存状態を有効な取引受付行に変換しない")
    void rejectsUnknownStoredState() throws SQLException {
        // Given
        stubRow("UNKNOWN", null, 0);

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberTradeGateDao.selectById(memberId))
                .withMessage("Invalid member trade gate state");
    }

    @Test
    @DisplayName("排他照会でも欠落した保存状態を有効な取引受付行に変換しない")
    void rejectsMissingStoredStateWhenLocking() throws SQLException {
        // Given
        stubRow(null, null, 0);

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberTradeGateDao.selectByIdForUpdate(memberId))
                .withMessage("Invalid member trade gate state");
    }

    private void stubStatement() {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.param("memberId", memberId)).thenReturn(statement);
    }

    private void stubRow(String state, UUID closureId, long version) throws SQLException {
        stubStatement();
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getObject("member_id", UUID.class)).thenReturn(memberId);
        Mockito.when(row.getString("state")).thenReturn(state);
        Mockito.when(row.getObject("active_closure_id", UUID.class)).thenReturn(closureId);
        Mockito.when(row.getLong("version")).thenReturn(version);
        Mockito.when(statement.query(Mockito.<RowMapper<MemberTradeGate>>any())).thenAnswer(invocation -> {
            RowMapper<MemberTradeGate> mapper = invocation.getArgument(0);
            Mockito.when(query.optional()).thenAnswer(ignored -> Optional.of(mapper.mapRow(row, 0)));
            return query;
        });
    }
}
