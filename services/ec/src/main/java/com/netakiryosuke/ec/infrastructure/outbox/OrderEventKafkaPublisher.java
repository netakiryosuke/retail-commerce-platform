package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;

class OrderEventKafkaPublisher {
    private static final String TOPIC = "retail.ec.order-events.v1";
    private final Producer<String, String> producer;

    OrderEventKafkaPublisher(Producer<String, String> producer) {
        this.producer = producer;
    }

    boolean publish(ClaimedOutboxEvent event) {
        try {
            producer.send(new ProducerRecord<>(TOPIC, event.orderId().toString(), event.payload()))
                    .get(40, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            // 送信結果不明を含め、元レコードのまま再送する。例外に含まれる生データを記録しない。
            return false;
        }
    }
}
