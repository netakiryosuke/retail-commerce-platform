package com.netakiryosuke.ec.infrastructure.publisher;

import com.netakiryosuke.ec.infrastructure.configuration.OutboxPublisherProperties;
import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao.ClaimedOutboxEvent;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.support.SendResult;

class OrderEventKafkaPublisherTest {
    private static final String TOPIC = "retail.ec.fixture-orders.v1";
    private static final Duration ACK_TIMEOUT = Duration.ofMillis(1250);
    private final KafkaOperations<String, String> kafkaOperations = Mockito.mock();
    private final OrderEventKafkaPublisher publisher = new OrderEventKafkaPublisher(kafkaOperations,
            new OutboxPublisherProperties(TOPIC, ACK_TIMEOUT));
    private final ClaimedOutboxEvent event = new ClaimedOutboxEvent(UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), 1, "{\"fixture\":true}");

    @Test
    @DisplayName("設定topicと正本注文IDキー・元のJSONでACKされた結果だけ成功とする")
    void publishOriginalRecord() {
        // Given
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC, event.orderId().toString(), event.payload());
        RecordMetadata metadata = new RecordMetadata(new TopicPartition(TOPIC, 0), 0, 0, 0, 0, 0);
        Mockito.when(kafkaOperations.send(TOPIC, event.orderId().toString(), event.payload()))
                .thenReturn(CompletableFuture.completedFuture(new SendResult<>(record, metadata)));

        // When
        boolean acknowledged = publisher.publish(event);

        // Then
        Assertions.assertThat(acknowledged).isTrue();
        Mockito.verify(kafkaOperations).send(TOPIC, event.orderId().toString(), event.payload());
    }

    @Test
    @DisplayName("送信失敗・ACK結果不明の場合は成功としない")
    void unknownAcknowledgement() {
        // Given
        Mockito.when(kafkaOperations.send(TOPIC, event.orderId().toString(), event.payload()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException()));

        // When
        boolean acknowledged = publisher.publish(event);

        // Then
        Assertions.assertThat(acknowledged).isFalse();
    }

    @Test
    @DisplayName("ACKを示すoffsetがなければ成功としない")
    void missingAcknowledgementOffset() {
        // Given
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC, event.orderId().toString(), event.payload());
        RecordMetadata metadata = new RecordMetadata(new TopicPartition(TOPIC, 0), -1, 0, 0, 0, 0);
        Mockito.when(kafkaOperations.send(TOPIC, event.orderId().toString(), event.payload()))
                .thenReturn(CompletableFuture.completedFuture(new SendResult<>(record, metadata)));

        // When
        boolean acknowledged = publisher.publish(event);

        // Then
        Assertions.assertThat(acknowledged).isFalse();
    }

    @Test
    @DisplayName("設定されたACK待機上限でタイムアウトした場合は成功としない")
    void acknowledgementTimeout() throws Exception {
        // Given
        CompletableFuture<SendResult<String, String>> future = Mockito.mock();
        Mockito.when(kafkaOperations.send(TOPIC, event.orderId().toString(), event.payload())).thenReturn(future);
        Mockito.when(future.get(ACK_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS)).thenThrow(new TimeoutException());

        // When
        boolean acknowledged = publisher.publish(event);

        // Then
        Assertions.assertThat(acknowledged).isFalse();
        Mockito.verify(future).get(ACK_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS);
    }

    @Test
    @DisplayName("ACK待機中の割込みは割込み状態を復元して失敗を返す")
    void acknowledgementInterrupted() throws Exception {
        // Given
        CompletableFuture<SendResult<String, String>> future = Mockito.mock();
        Mockito.when(kafkaOperations.send(TOPIC, event.orderId().toString(), event.payload())).thenReturn(future);
        Mockito.when(future.get(ACK_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS)).thenThrow(new InterruptedException());

        // When
        boolean acknowledged;
        boolean interrupted;
        try {
            acknowledged = publisher.publish(event);
            interrupted = Thread.currentThread().isInterrupted();
        } finally {
            Thread.interrupted();
        }

        // Then
        Assertions.assertThat(acknowledged).isFalse();
        Assertions.assertThat(interrupted).isTrue();
    }

    @Test
    @DisplayName("送信自体が同期例外を返した場合も成功としない")
    void synchronousFailure() {
        // Given
        Mockito.when(kafkaOperations.send(TOPIC, event.orderId().toString(), event.payload()))
                .thenThrow(new IllegalStateException());

        // When
        boolean acknowledged = publisher.publish(event);

        // Then
        Assertions.assertThat(acknowledged).isFalse();
    }
}
