package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.support.SendResult;

class OrderEventKafkaPublisher {
    private static final String TOPIC = "retail.ec.order-events.v1";
    private static final long ACK_TIMEOUT_SECONDS = 40;
    private final KafkaOperations<String, String> kafkaOperations;

    OrderEventKafkaPublisher(KafkaOperations<String, String> kafkaOperations) {
        this.kafkaOperations = kafkaOperations;
    }

    boolean publish(ClaimedOutboxEvent event) {
        try {
            SendResult<String, String> result = kafkaOperations
                    .send(TOPIC, event.orderId().toString(), event.payload())
                    .get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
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
