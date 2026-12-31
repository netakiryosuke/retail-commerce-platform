package com.netakiryosuke.ec.infrastructure.outbox;

class OrderEventKafkaPublisher {
    private static final String TOPIC = "retail.ec.order-events.v1";
    private final AcknowledgedKafkaTransport transport;

    OrderEventKafkaPublisher(AcknowledgedKafkaTransport transport) {
        this.transport = transport;
    }

    boolean publish(ClaimedOutboxEvent event) {
        try {
            transport.sendAndAwaitAcknowledgement(TOPIC, event.orderId().toString(), event.payload());
            return true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } catch (RuntimeException exception) {
            // 送信結果不明を含め、元レコードのまま再送する。生ペイロードを記録しない。
            return false;
        }
    }
}
