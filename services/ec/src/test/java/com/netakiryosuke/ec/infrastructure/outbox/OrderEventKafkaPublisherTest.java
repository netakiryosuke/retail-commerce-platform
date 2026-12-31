package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class OrderEventKafkaPublisherTest {
    private final AcknowledgedKafkaTransport transport = Mockito.mock(AcknowledgedKafkaTransport.class);
    private final OrderEventKafkaPublisher publisher = new OrderEventKafkaPublisher(transport);
    private final ClaimedOutboxEvent event = new ClaimedOutboxEvent(UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), 1, "{\"fixture\":true}");

    @Test
    @DisplayName("固定topicと正本注文IDキー・元のJSONでACKされるまで送信する")
    void publishOriginalRecord() throws Exception {
        // Given
        Mockito.doNothing().when(transport).sendAndAwaitAcknowledgement(
                "retail.ec.order-events.v1", event.orderId().toString(), event.payload());
        // When
        boolean acknowledged = publisher.publish(event);
        // Then
        Assertions.assertThat(acknowledged).isTrue();
        Mockito.verify(transport).sendAndAwaitAcknowledgement(
                "retail.ec.order-events.v1", event.orderId().toString(), event.payload());
    }

    @Test
    @DisplayName("ACK結果不明の場合は成功としない")
    void unknownAcknowledgement() throws Exception {
        // Given
        Mockito.doThrow(new IllegalStateException()).when(transport).sendAndAwaitAcknowledgement(
                "retail.ec.order-events.v1", event.orderId().toString(), event.payload());
        // When
        boolean acknowledged = publisher.publish(event);
        // Then
        Assertions.assertThat(acknowledged).isFalse();
    }
}
