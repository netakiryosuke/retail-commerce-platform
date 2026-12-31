package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class OutboxDeliveryJobTest {
    private final OutboxDeliveryStore outboxDeliveryStore = Mockito.mock(OutboxDeliveryStore.class);
    private final OrderEventKafkaPublisher orderEventKafkaPublisher = Mockito.mock(OrderEventKafkaPublisher.class);
    private final OutboxDeliveryJob job = new OutboxDeliveryJob(outboxDeliveryStore, orderEventKafkaPublisher);
    private final ClaimedOutboxEvent event = new ClaimedOutboxEvent(UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), 1, "{\"fixture\":true}");

    @Test
    @DisplayName("処理権の取得後に送信し、Kafka応答成功後にだけ送信済みへ更新する")
    void acknowledgeOnlyAfterPublish() {
        // Given
        Mockito.when(outboxDeliveryStore.claim()).thenReturn(Optional.of(event));
        Mockito.when(orderEventKafkaPublisher.publish(event)).thenReturn(true);
        Mockito.when(outboxDeliveryStore.acknowledge(event)).thenReturn(true);
        // When
        job.deliverNext();
        // Then
        InOrder order = Mockito.inOrder(outboxDeliveryStore, orderEventKafkaPublisher);
        order.verify(outboxDeliveryStore).claim();
        order.verify(orderEventKafkaPublisher).publish(event);
        order.verify(outboxDeliveryStore).acknowledge(event);
        Mockito.verify(outboxDeliveryStore, Mockito.never()).retry(event);
    }

    @Test
    @DisplayName("送信失敗・結果不明時は送信済みにせず同一処理権で再試行を予約する")
    void retryAfterPublishFailure() {
        // Given
        Mockito.when(outboxDeliveryStore.claim()).thenReturn(Optional.of(event));
        Mockito.when(orderEventKafkaPublisher.publish(event)).thenReturn(false);
        // When
        job.deliverNext();
        // Then
        Mockito.verify(outboxDeliveryStore).retry(event);
        Mockito.verify(outboxDeliveryStore, Mockito.never()).acknowledge(event);
    }

    @Test
    @DisplayName("送信成功後にDB応答を喪失しても別イベント生成や失敗上書きを行わない")
    void acknowledgeFailureLeavesLeaseForRecovery() {
        // Given
        Mockito.when(outboxDeliveryStore.claim()).thenReturn(Optional.of(event));
        Mockito.when(orderEventKafkaPublisher.publish(event)).thenReturn(true);
        Mockito.when(outboxDeliveryStore.acknowledge(event)).thenThrow(new IllegalStateException());
        // When
        job.deliverNext();
        // Then
        Mockito.verify(outboxDeliveryStore).acknowledge(event);
        Mockito.verify(outboxDeliveryStore, Mockito.never()).retry(event);
    }

    @Test
    @DisplayName("配信可能なイベントがなければKafkaへ送信しない")
    void noPendingEvent() {
        // Given
        Mockito.when(outboxDeliveryStore.claim()).thenReturn(Optional.empty());
        // When
        job.deliverNext();
        // Then
        Mockito.verifyNoInteractions(orderEventKafkaPublisher);
    }
}
