package com.netakiryosuke.ec.infrastructure.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

class OutboxDeliveryJob {
    private static final Logger LOGGER = LoggerFactory.getLogger(OutboxDeliveryJob.class);
    private final OutboxDeliveryStore outboxDeliveryStore;
    private final OrderEventKafkaPublisher orderEventKafkaPublisher;

    OutboxDeliveryJob(OutboxDeliveryStore outboxDeliveryStore,
            OrderEventKafkaPublisher orderEventKafkaPublisher) {
        this.outboxDeliveryStore = outboxDeliveryStore;
        this.orderEventKafkaPublisher = orderEventKafkaPublisher;
    }

    @Scheduled(fixedDelay = 1000)
    void deliverNext() {
        try {
            outboxDeliveryStore.claim().ifPresent(this::deliver);
        } catch (RuntimeException exception) {
            // DB処理失敗時は処理権の期限切れ後に回収する。ペイロードや接続情報をログに出さない。
            LOGGER.warn("Outbox delivery operation failed");
        }
    }

    @Scheduled(fixedDelay = 60000)
    void reportBacklog() {
        try {
            OutboxDeliveryStore.Backlog backlog = outboxDeliveryStore.backlog();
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
            if (!outboxDeliveryStore.acknowledge(event)) {
                LOGGER.warn("Outbox acknowledgement lost its lease: {}", event.eventId());
            }
        } else {
            LOGGER.warn("Outbox delivery failed: {}", event.eventId());
            outboxDeliveryStore.retry(event);
        }
    }
}
