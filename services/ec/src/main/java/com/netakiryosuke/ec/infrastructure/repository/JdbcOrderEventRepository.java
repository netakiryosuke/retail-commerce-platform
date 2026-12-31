package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.event.OrderEvent;
import com.netakiryosuke.ec.domain.repository.OrderEventRepository;
import com.netakiryosuke.ec.infrastructure.serialization.OrderEventJsonEncoder;
import java.sql.Types;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class JdbcOrderEventRepository implements OrderEventRepository {
    private final JdbcClient jdbcClient;
    private final OrderEventJsonEncoder encoder = new OrderEventJsonEncoder();

    public JdbcOrderEventRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public OrderEvent save(OrderEvent event) {
        String payload = encoder.encode(event);
        if (!persistLocked(event, payload)) {
            throw new IllegalStateException("Outboxの永続化に失敗しました");
        }
        return event;
    }

    private boolean persistLocked(OrderEvent event, String payload) {
        try {
            appendLocked(event, payload);
            return true;
        } catch (DataAccessException exception) {
            // DB由来の例外に生イベントやSQLの値が入るため、結果だけを安全なTX失敗境界へ渡す。
            return false;
        }
    }

    private void appendLocked(OrderEvent event, String payload) {
        UUID memberId = jdbcClient.sql("""
                SELECT member_id FROM ec.ec_orders WHERE id = :orderId FOR UPDATE
                """)
                .param("orderId", event.orderId())
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("元注文が存在しません"));
        if (!memberId.equals(event.memberId())) {
            throw new IllegalStateException("元注文と会員参照が不一致です");
        }

        ExistingEvents existing = jdbcClient.sql("""
                SELECT
                    COUNT(*) AS conflicts,
                    COUNT(*) FILTER (
                        WHERE event_id = :eventId
                          AND order_id = :orderId
                          AND order_sequence = :orderSequence
                          AND business_key = :businessKey
                          AND payload = CAST(:payload AS JSONB)
                    ) AS identical
                FROM ec.outbox_events
                WHERE event_id = :eventId
                   OR business_key = :businessKey
                   OR (order_id = :orderId AND order_sequence = :orderSequence)
                """)
                .param("eventId", event.eventId())
                .param("orderId", event.orderId())
                .param("orderSequence", event.orderSequence())
                .param("businessKey", event.businessKey())
                .param("payload", payload)
                .query((resultSet, rowNum) -> new ExistingEvents(
                        resultSet.getLong("conflicts"), resultSet.getLong("identical")))
                .single();
        if (existing.conflicts() > 0) {
            if (existing.conflicts() == 1 && existing.identical() == 1) {
                return;
            }
            throw new IllegalStateException("Outboxの業務キー・イベントID・順序の不整合");
        }

        int inserted = jdbcClient.sql("""
                INSERT INTO ec.outbox_events (
                    event_id,
                    order_id,
                    order_sequence,
                    business_key,
                    event_type,
                    schema_version,
                    payload,
                    occurred_at,
                    state,
                    attempt_count,
                    next_attempt_at
                )
                SELECT
                    :eventId,
                    :orderId,
                    :orderSequence,
                    :businessKey,
                    :eventType,
                    1,
                    CAST(:payload AS JSONB),
                    CAST(CAST(:payload AS JSONB) ->> 'occurredAt' AS TIMESTAMPTZ),
                    'PENDING',
                    0,
                    CURRENT_TIMESTAMP
                WHERE :orderSequence = (
                    SELECT COALESCE(MAX(order_sequence), 0) + 1
                    FROM ec.outbox_events WHERE order_id = :orderId
                )
                AND (:eventType <> 'ReturnRefunded' OR EXISTS (
                    SELECT 1 FROM ec.outbox_events AS shipment_event
                    WHERE shipment_event.order_id = :orderId
                      AND shipment_event.event_type = 'OrderShipped'
                      AND shipment_event.payload -> 'payload' ->> 'shipmentId' = :originalShipmentId
                ))
                """)
                .param("eventId", event.eventId())
                .param("orderId", event.orderId())
                .param("orderSequence", event.orderSequence())
                .param("businessKey", event.businessKey())
                .param("eventType", event.eventType())
                .param("originalShipmentId", event.payload() instanceof OrderEvent.Refunded refunded
                        ? refunded.originalShipmentId().toString() : null, Types.VARCHAR)
                .param("payload", payload)
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("Outboxイベントの注文順序が連続していません");
        }
    }

    private record ExistingEvents(
            long conflicts,
            long identical
    ) {
    }
}
