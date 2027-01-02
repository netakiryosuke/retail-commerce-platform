package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.OrderEventType;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InboundEventTest {
    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final BusinessKey businessKey = new BusinessKey("immutable-key");
    private final PayloadHash payloadHash = new PayloadHash(new byte[32]);
    private final Instant processedAt = Instant.EPOCH;

    @Test
    @DisplayName("再送の処理時刻が異なっても全証跡一致で同一と判定する")
    void matchesRedeliveryEvidence() {
        // Given
        InboundEvent original = event(1, processedAt);
        InboundEvent replay = event(1, processedAt.plusSeconds(1));
        // When・Then
        Assertions.assertThat(original.matchesEvidence(replay)).isTrue();
        Assertions.assertThat(original.processedAt()).isEqualTo(processedAt);
    }

    @Test
    @DisplayName("識別子、注文、順序、業務キー、内容、種別の一つでも異なれば再送同一と判定しない")
    void rejectsMismatchedEvidence() {
        // Given
        byte[] otherBytes = new byte[32];
        otherBytes[0] = 1;
        InboundEvent original = event(1, processedAt);
        List<InboundEvent> mismatches = List.of(
                new InboundEvent(UUID.randomUUID(), orderId, 1, businessKey, payloadHash, OrderEventType.ORDER_ACCEPTED, processedAt),
                new InboundEvent(eventId, UUID.randomUUID(), 1, businessKey, payloadHash, OrderEventType.ORDER_ACCEPTED, processedAt),
                event(2, processedAt),
                new InboundEvent(eventId, orderId, 1, new BusinessKey("different-key"), payloadHash, OrderEventType.ORDER_ACCEPTED, processedAt),
                new InboundEvent(eventId, orderId, 1, businessKey, new PayloadHash(otherBytes), OrderEventType.ORDER_ACCEPTED, processedAt),
                new InboundEvent(eventId, orderId, 1, businessKey, payloadHash, OrderEventType.ORDER_SHIPPED, processedAt));
        // When・Then
        Assertions.assertThat(mismatches).noneMatch(original::matchesEvidence);
        Assertions.assertThat(original.matchesEvidence(null)).isFalse();
    }

    @Test
    @DisplayName("受信順序は1以上でJSON安全整数上限を超えず証跡必須項目を欠かさない")
    void validatesEvidence() {
        // Given
        // When・Then
        Assertions.assertThat(event(SalesNumbers.MAX, processedAt).orderSequence()).isEqualTo(SalesNumbers.MAX);
        Assertions.assertThatThrownBy(() -> event(0, processedAt)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> event(SalesNumbers.MAX + 1, processedAt)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> event(1, null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InboundEvent(null, orderId, 1, businessKey, payloadHash,
                OrderEventType.ORDER_ACCEPTED, processedAt)).isInstanceOf(ConstraintViolationException.class);
    }

    private InboundEvent event(long sequence, Instant time) {
        return new InboundEvent(eventId, orderId, sequence, businessKey, payloadHash, OrderEventType.ORDER_ACCEPTED, time);
    }
}
