package com.netakiryosuke.core.infrastructure.dao;

import com.netakiryosuke.core.domain.entity.OrderEventProgress;
import com.netakiryosuke.core.infrastructure.dto.OrderEventProgressRow;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OrderEventProgressDao {
    private final JdbcClient jdbcClient;

    public OrderEventProgressDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<OrderEventProgressRow> selectByIdForUpdate(UUID orderId) {
        return jdbcClient.sql("""
                SELECT
                    order_id,
                    last_sequence,
                    state,
                    updated_at
                FROM core.order_event_progresses
                WHERE order_id = :orderId
                FOR UPDATE
                """)
                .param("orderId", orderId)
                .query(OrderEventProgressRow.class)
                .optional();
    }

    public int update(OrderEventProgress progress) {
        return jdbcClient.sql("""
                UPDATE core.order_event_progresses
                SET last_sequence = :lastSequence, state = :state, updated_at = :updatedAt
                WHERE order_id = :orderId AND last_sequence = :previousSequence
                """)
                .param("orderId", progress.orderId())
                .param("lastSequence", progress.lastSequence())
                .param("previousSequence", progress.lastSequence() - 1)
                .param("state", progress.state().name())
                .param("updatedAt", progress.updatedAt().atOffset(ZoneOffset.UTC))
                .update();
    }
}
