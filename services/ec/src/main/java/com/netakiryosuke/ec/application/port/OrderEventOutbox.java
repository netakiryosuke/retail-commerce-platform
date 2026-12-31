package com.netakiryosuke.ec.application.port;

import java.time.OffsetDateTime;
import java.util.UUID;

public interface OrderEventOutbox {
    // 業務結果から組み立て、共有schemaと業務制約を照合済みのイベントだけを、元注文TXで追加する。
    void append(UUID eventId, UUID orderId, long orderSequence, String businessKey,
            String eventType, OffsetDateTime occurredAt, String payload);
}
