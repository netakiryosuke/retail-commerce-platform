package com.netakiryosuke.core.infrastructure.dao;

import com.netakiryosuke.core.domain.entity.InboundEvent;
import com.netakiryosuke.core.infrastructure.dto.InboundEventRow;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InboundEventDao {
    private final JdbcClient jdbcClient;

    public InboundEventDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<InboundEventRow> selectByEvidenceKeys(InboundEvent evidence) {
        return jdbcClient.sql("""
                SELECT
                    event_id,
                    order_id,
                    order_sequence,
                    business_key,
                    payload_hash,
                    event_type,
                    processed_at
                FROM core.inbound_events
                WHERE event_id = :eventId OR business_key = :businessKey
                    OR (order_id = :orderId AND order_sequence = :orderSequence)
                """)
                .param("eventId", evidence.eventId())
                .param("businessKey", evidence.businessKey().value())
                .param("orderId", evidence.orderId())
                .param("orderSequence", evidence.orderSequence())
                .query(InboundEventRow.class)
                .list();
    }

    public void insert(InboundEvent event, String eventType) {
        int inserted = jdbcClient.sql("""
                INSERT INTO core.inbound_events
                    (event_id, order_id, order_sequence, business_key, payload_hash, event_type, processed_at)
                VALUES (:eventId, :orderId, :orderSequence, :businessKey, :payloadHash, :eventType, :processedAt)
                """)
                .param("eventId", event.eventId())
                .param("orderId", event.orderId())
                .param("orderSequence", event.orderSequence())
                .param("businessKey", event.businessKey().value())
                .param("payloadHash", event.payloadHash().value())
                .param("eventType", eventType)
                .param("processedAt", event.processedAt().atOffset(ZoneOffset.UTC))
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("Inbound event insertion failed");
        }
    }
}
