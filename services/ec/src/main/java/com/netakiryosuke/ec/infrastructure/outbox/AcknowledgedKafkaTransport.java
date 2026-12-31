package com.netakiryosuke.ec.infrastructure.outbox;

// 結果不明を成功扱いすると未送信イベントを失うため、ACKを確認できない場合は例外を返す。
public interface AcknowledgedKafkaTransport {
    void sendAndAwaitAcknowledgement(String topic, String key, String payload) throws InterruptedException;
}
