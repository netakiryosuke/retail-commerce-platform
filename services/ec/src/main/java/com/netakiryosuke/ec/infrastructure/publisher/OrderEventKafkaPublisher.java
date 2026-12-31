package com.netakiryosuke.ec.infrastructure.publisher;

import com.netakiryosuke.ec.infrastructure.configuration.OutboxPublisherProperties;
import com.netakiryosuke.ec.infrastructure.dao.OutboxDeliveryDao.ClaimedOutboxEvent;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.support.SendResult;

public class OrderEventKafkaPublisher {
    private final KafkaOperations<String, String> kafkaOperations;
    private final OutboxPublisherProperties properties;

    public OrderEventKafkaPublisher(KafkaOperations<String, String> kafkaOperations,
            OutboxPublisherProperties properties) {
        this.kafkaOperations = kafkaOperations;
        this.properties = properties;
    }

    public boolean publish(ClaimedOutboxEvent event) {
        try {
            SendResult<String, String> result = kafkaOperations
                    .send(properties.topic(), event.orderId().toString(), event.payload())
                    .get(properties.ackTimeout().toNanos(), TimeUnit.NANOSECONDS);
            return result != null && result.getRecordMetadata() != null && result.getRecordMetadata().hasOffset();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            // 送信結果不明を含め、元レコードを再送する。例外に生ペイロードが含まれ得るため記録しない。
            return false;
        }
    }
}
