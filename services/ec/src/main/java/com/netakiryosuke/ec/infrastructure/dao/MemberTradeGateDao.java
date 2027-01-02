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
        return jdbcClient.sql("""
                SELECT
                    member_id,
                    state,
                    active_closure_id,
                    version
                FROM ec.member_trade_gates
                WHERE member_id = :memberId
                """)
                .param("memberId", memberId)
                .query((row, rowNumber) -> new MemberTradeGate(
                        row.getObject("member_id", UUID.class),
                        MemberTradeGateState.from(row.getString("state")),
                        row.getObject("active_closure_id", UUID.class),
                        row.getLong("version")))
                .optional();
    }

    public Optional<MemberTradeGate> selectByIdForUpdate(UUID memberId) {
        return jdbcClient.sql("""
                SELECT
                    member_id,
                    state,
                    active_closure_id,
                    version
                FROM ec.member_trade_gates
                WHERE member_id = :memberId
                FOR UPDATE
                """)
                .param("memberId", memberId)
                .query((row, rowNumber) -> new MemberTradeGate(
                        row.getObject("member_id", UUID.class),
                        MemberTradeGateState.from(row.getString("state")),
                        row.getObject("active_closure_id", UUID.class),
                        row.getLong("version")))
                .optional();
    }
}
