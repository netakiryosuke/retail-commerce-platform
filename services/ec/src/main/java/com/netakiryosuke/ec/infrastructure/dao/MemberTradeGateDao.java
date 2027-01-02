package com.netakiryosuke.ec.infrastructure.dao;

import com.netakiryosuke.ec.domain.entity.MemberTradeGate;
import com.netakiryosuke.ec.domain.valueobject.MemberTradeGateState;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class MemberTradeGateDao {
    private final JdbcClient jdbcClient;

    public MemberTradeGateDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<MemberTradeGate> selectById(UUID memberId) {
        return selectGate(jdbcClient.sql("""
                SELECT
                    member_id,
                    state,
                    active_closure_id,
                    version
                FROM ec.member_trade_gates
                WHERE member_id = :memberId
                """), memberId);
    }

    public Optional<MemberTradeGate> selectByIdForUpdate(UUID memberId) {
        return selectGate(jdbcClient.sql("""
                SELECT
                    member_id,
                    state,
                    active_closure_id,
                    version
                FROM ec.member_trade_gates
                WHERE member_id = :memberId
                FOR UPDATE
                """), memberId);
    }

    private Optional<MemberTradeGate> selectGate(JdbcClient.StatementSpec statement, UUID memberId) {
        return statement
                .param("memberId", memberId)
                .query((row, rowNumber) -> new MemberTradeGate(
                        row.getObject("member_id", UUID.class),
                        state(row.getString("state")),
                        row.getObject("active_closure_id", UUID.class),
                        row.getLong("version")))
                .optional();
    }

    private static MemberTradeGateState state(String value) {
        return switch (value) {
            case "ACTIVE" -> MemberTradeGateState.ACTIVE;
            case "PREPARED" -> MemberTradeGateState.PREPARED;
            case "CLOSED" -> MemberTradeGateState.CLOSED;
            case null, default -> throw new IllegalStateException("Invalid stored member trade gate state");
        };
    }
}
