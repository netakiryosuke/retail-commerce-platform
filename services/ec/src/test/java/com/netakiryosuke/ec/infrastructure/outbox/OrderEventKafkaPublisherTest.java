package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.UUID;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderEventKafkaPublisherTest {
    @Test
    @DisplayName("固定トピックに注文IDをキーとし、元ペイロードを変更せず配信する")
    void publishOriginalRecord() {
        // Given
        ClaimedOutboxEvent event = new ClaimedOutboxEvent(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 1, "{\"fixture\":true}");
        try (MockProducer<String, String> producer = new MockProducer<>(true,
                new StringSerializer(), new StringSerializer())) {
            OrderEventKafkaPublisher publisher = new OrderEventKafkaPublisher(producer);
            // When
            boolean sent = publisher.publish(event);
            // Then
            Assertions.assertThat(sent).isTrue();
            Assertions.assertThat(producer.history()).containsExactly(
                    new ProducerRecord<>("retail.ec.order-events.v1", event.orderId().toString(), event.payload()));
        }
    }

    @Test
    @DisplayName("Kafkaの送信エラーを送信成功として扱わない")
    void publishFailure() {
        // Given
        ClaimedOutboxEvent event = new ClaimedOutboxEvent(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 1, "{\"fixture\":true}");
        try (MockProducer<String, String> producer = new MockProducer<>(true,
                new StringSerializer(), new StringSerializer())) {
            producer.close();
            OrderEventKafkaPublisher publisher = new OrderEventKafkaPublisher(producer);
            // When
            boolean sent = publisher.publish(event);
            // Then
            Assertions.assertThat(sent).isFalse();
        }
    }
}
