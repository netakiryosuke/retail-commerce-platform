package com.netakiryosuke.ec.infrastructure.outbox;

import com.netakiryosuke.ec.application.port.OrderEventOutbox;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class JdbcOrderEventOutbox implements OrderEventOutbox {
    private final JdbcClient jdbcClient;

    public JdbcOrderEventOutbox(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    // 呼出元は注文行をロックし、契約を検証した同一業務TX内で新規イベントを確定する。
    // 冪等な業務再実行は既存の確定結果を返し、新たなイベントを割り当てない。
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID eventId, UUID orderId, long orderSequence, String businessKey,
            String eventType, OffsetDateTime occurredAt, String payload) {
        if (eventId.version() != 7) {
            throw new IllegalArgumentException("新規イベントIDはUUIDv7が必要です");
        }
        int inserted = jdbcClient.sql("""
                INSERT INTO ec.outbox_events (
                    event_id, order_id, order_sequence, business_key, event_type, schema_version,
                    payload, occurred_at, state, attempt_count, next_attempt_at
                )
                SELECT :eventId, :orderId, :orderSequence, :businessKey, :eventType, 1,
                       CAST(:payload AS JSONB), :occurredAt, 'PENDING', 0, CURRENT_TIMESTAMP
                WHERE :orderSequence = (
                    SELECT COALESCE(MAX(order_sequence), 0) + 1
                    FROM ec.outbox_events WHERE order_id = :orderId
                )
                """)
                .param("eventId", eventId)
                .param("orderId", orderId)
                .param("orderSequence", orderSequence)
                .param("businessKey", businessKey)
                .param("eventType", eventType)
                .param("occurredAt", occurredAt)
                .param("payload", payload)
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("Outboxイベントの注文順序が連続していません");
        }
    }
}
