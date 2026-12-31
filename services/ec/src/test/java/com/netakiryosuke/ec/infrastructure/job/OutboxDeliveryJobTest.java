package com.netakiryosuke.ec.infrastructure.job;

import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao.ClaimedOutboxEvent;
import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao;
import com.netakiryosuke.ec.infrastructure.publisher.OrderEventKafkaPublisher;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class OutboxDeliveryJobTest {
    private final OutboxDeliveryDao outboxDeliveryDao = Mockito.mock(OutboxDeliveryDao.class);
    private final OrderEventKafkaPublisher orderEventKafkaPublisher = Mockito.mock(OrderEventKafkaPublisher.class);
    private final OutboxDeliveryJob job = new OutboxDeliveryJob(outboxDeliveryDao, orderEventKafkaPublisher);
    private final ClaimedOutboxEvent event = new ClaimedOutboxEvent(UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), 1, "{\"fixture\":true}");

    @Test
    @DisplayName("処理権の取得後に送信し、Kafka応答成功後にだけ送信済みへ更新する")
    void acknowledgeOnlyAfterPublish() {
        // Given
        Mockito.when(outboxDeliveryDao.claim()).thenReturn(Optional.of(event));
        Mockito.when(orderEventKafkaPublisher.publish(event)).thenReturn(true);
        Mockito.when(outboxDeliveryDao.acknowledge(event)).thenReturn(true);
        // When
        job.deliverNext();
        // Then
        InOrder order = Mockito.inOrder(outboxDeliveryDao, orderEventKafkaPublisher);
        order.verify(outboxDeliveryDao).claim();
        order.verify(orderEventKafkaPublisher).publish(event);
        order.verify(outboxDeliveryDao).acknowledge(event);
        Mockito.verify(outboxDeliveryDao, Mockito.never()).retry(event);
    }

    @Test
    @DisplayName("送信失敗・結果不明時は送信済みにせず同一処理権で再試行を予約する")
    void retryAfterPublishFailure() {
        // Given
        Mockito.when(outboxDeliveryDao.claim()).thenReturn(Optional.of(event));
        Mockito.when(orderEventKafkaPublisher.publish(event)).thenReturn(false);
        // When
        job.deliverNext();
        // Then
        Mockito.verify(outboxDeliveryDao).retry(event);
        Mockito.verify(outboxDeliveryDao, Mockito.never()).acknowledge(event);
    }

    @Test
    @DisplayName("送信成功後にDB応答を喪失しても別イベント生成や失敗上書きを行わない")
    void acknowledgeFailureLeavesLeaseForRecovery() {
        // Given
        Mockito.when(outboxDeliveryDao.claim()).thenReturn(Optional.of(event));
        Mockito.when(orderEventKafkaPublisher.publish(event)).thenReturn(true);
        Mockito.when(outboxDeliveryDao.acknowledge(event)).thenThrow(new IllegalStateException());
        // When
        job.deliverNext();
        // Then
        Mockito.verify(outboxDeliveryDao).acknowledge(event);
        Mockito.verify(outboxDeliveryDao, Mockito.never()).retry(event);
    }

    @Test
    @DisplayName("配信可能なイベントがなければKafkaへ送信しない")
    void noPendingEvent() {
        // Given
        Mockito.when(outboxDeliveryDao.claim()).thenReturn(Optional.empty());
        // When
        job.deliverNext();
        // Then
        Mockito.verifyNoInteractions(orderEventKafkaPublisher);
    }
}
