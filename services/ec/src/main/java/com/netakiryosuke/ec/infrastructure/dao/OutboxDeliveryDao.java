package com.netakiryosuke.ec.infrastructure.dao;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class OutboxDeliveryDao {
    private final JdbcClient jdbcClient;

    public OutboxDeliveryDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    // DBロックは外部送信に持ち出さず、処理権を永続化してからコミットする。
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<ClaimedOutboxEvent> claim() {
        return jdbcClient.sql("""
                WITH candidate AS (
                    SELECT current_event.event_id
                    FROM ec.outbox_events AS current_event
                    WHERE ((current_event.state = 'PENDING' AND current_event.next_attempt_at <= CLOCK_TIMESTAMP())
                        OR (current_event.state = 'CLAIMED' AND current_event.lease_until <= CLOCK_TIMESTAMP()))
                      AND NOT EXISTS (
                          SELECT 1 FROM ec.outbox_events AS preceding_event
                          WHERE preceding_event.order_id = current_event.order_id
                            AND preceding_event.order_sequence < current_event.order_sequence
                            AND preceding_event.state <> 'SENT'
                      )
                    ORDER BY current_event.next_attempt_at, current_event.event_id
                    LIMIT 1
                    FOR UPDATE OF current_event SKIP LOCKED
                )
                UPDATE ec.outbox_events AS claimed
                SET state = 'CLAIMED', lease_id = :leaseId,
                    lease_until = CLOCK_TIMESTAMP() + INTERVAL '120 seconds',
                    attempt_count = claimed.attempt_count + 1,
                    last_error_code = CASE WHEN claimed.state = 'CLAIMED'
                                           THEN 'CLAIM_EXPIRED' ELSE claimed.last_error_code END
                FROM candidate
                WHERE claimed.event_id = candidate.event_id
                RETURNING
                    claimed.event_id,
                    claimed.order_id,
                    claimed.lease_id,
                    claimed.attempt_count,
                    CAST(claimed.payload AS TEXT) AS wire_payload
                """)
                .param("leaseId", UUID.randomUUID())
                .query((resultSet, rowNum) -> new ClaimedOutboxEvent(
                        resultSet.getObject("event_id", UUID.class),
                        resultSet.getObject("order_id", UUID.class),
                        resultSet.getObject("lease_id", UUID.class),
                        resultSet.getInt("attempt_count"),
                        resultSet.getString("wire_payload")))
                .optional();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean acknowledge(ClaimedOutboxEvent event) {
        return jdbcClient.sql("""
                UPDATE ec.outbox_events
                SET state = 'SENT', sent_at = CLOCK_TIMESTAMP(), lease_id = NULL,
                    lease_until = NULL, last_error_code = NULL
                WHERE event_id = :eventId AND state = 'CLAIMED'
                  AND lease_id = :leaseId AND lease_until > CLOCK_TIMESTAMP()
                """)
                .param("eventId", event.eventId())
                .param("leaseId", event.leaseId())
                .update() == 1;
    }

    @Transactional(readOnly = true)
    public Backlog backlog() {
        return jdbcClient.sql("""
                SELECT
                    COUNT(*) AS unsent_count,
                    MIN(occurred_at) AS oldest_occurred_at
                FROM ec.outbox_events
                WHERE state <> 'SENT'
                """)
                .query((resultSet, rowNum) -> new Backlog(
                        resultSet.getLong("unsent_count"),
                        resultSet.getObject("oldest_occurred_at", OffsetDateTime.class)))
                .single();
    }

    public record Backlog(
            long unsentCount,
            OffsetDateTime oldestOccurredAt
    ) {
    }

    public record ClaimedOutboxEvent(
            UUID eventId,
            UUID orderId,
            UUID leaseId,
            int attemptCount,
            String payload
    ) {
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean retry(ClaimedOutboxEvent event) {
        int delaySeconds = 1 << Math.min(event.attemptCount() + 2, 8);
        return jdbcClient.sql("""
                UPDATE ec.outbox_events
                SET state = 'PENDING', lease_id = NULL, lease_until = NULL,
                    next_attempt_at = CLOCK_TIMESTAMP() + :delaySeconds * INTERVAL '1 second',
                    last_error_code = 'KAFKA_SEND_FAILED'
                WHERE event_id = :eventId AND state = 'CLAIMED'
                  AND lease_id = :leaseId AND lease_until > CLOCK_TIMESTAMP()
                """)
                .param("delaySeconds", delaySeconds)
                .param("eventId", event.eventId())
                .param("leaseId", event.leaseId())
                .update() == 1;
    }
}
