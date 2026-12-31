package com.netakiryosuke.ec.infrastructure.job;

import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao.ClaimedOutboxEvent;
import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao;
import com.netakiryosuke.ec.infrastructure.publisher.OrderEventKafkaPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class OutboxDeliveryJob {
    private static final Logger LOGGER = LoggerFactory.getLogger(OutboxDeliveryJob.class);
    private final OutboxDeliveryDao outboxDeliveryDao;
    private final OrderEventKafkaPublisher orderEventKafkaPublisher;

    public OutboxDeliveryJob(OutboxDeliveryDao outboxDeliveryDao,
            OrderEventKafkaPublisher orderEventKafkaPublisher) {
        this.outboxDeliveryDao = outboxDeliveryDao;
        this.orderEventKafkaPublisher = orderEventKafkaPublisher;
    }

    public void deliverNext() {
        try {
            outboxDeliveryDao.claim().ifPresent(this::deliver);
        } catch (RuntimeException exception) {
            // DB処理失敗時は処理権の期限切れ後に回収する。ペイロードや接続情報をログに出さない。
            LOGGER.warn("Outbox delivery operation failed");
        }
    }

    public void reportBacklog() {
        try {
            OutboxDeliveryDao.Backlog backlog = outboxDeliveryDao.backlog();
            if (backlog.unsentCount() > 0) {
                LOGGER.info("Outbox backlog: count={}, oldest={}", backlog.unsentCount(),
                        backlog.oldestOccurredAt());
            }
        } catch (RuntimeException exception) {
            LOGGER.warn("Outbox backlog check failed");
        }
    }

    private void deliver(ClaimedOutboxEvent event) {
        if (orderEventKafkaPublisher.publish(event)) {
            if (!outboxDeliveryDao.acknowledge(event)) {
                LOGGER.warn("Outbox acknowledgement lost its lease: {}", event.eventId());
            }
        } else {
            LOGGER.warn("Outbox delivery failed: {}", event.eventId());
            outboxDeliveryDao.retry(event);
        }
    }
}
