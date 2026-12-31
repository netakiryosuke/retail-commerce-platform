package com.netakiryosuke.ec.infrastructure.outbox;

/**
 * Kafka client adapter must return only after broker ACK (acks=all, idempotence enabled).
 * Uncertain outcomes must throw; caller will preserve and retry the original record.
 */
public interface AcknowledgedKafkaTransport {
    void sendAndAwaitAcknowledgement(String topic, String key, String payload) throws InterruptedException;
}
