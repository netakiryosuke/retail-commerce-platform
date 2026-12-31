package com.netakiryosuke.ec.application.outbox;

public interface OrderEventOutbox {
    // 同じ注文確定TX内の正本id・版・操作結果を使用する。配信側で採番・業務確定を行わない。
    void append(OrderEvent event);
}
