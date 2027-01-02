package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.OrderEventType;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import jakarta.validation.ConstraintViolationException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
    @DisplayName("同一eventIdでも元wireの空白・キー順・escape・業務値が変われば別の受信証跡になる")
    void distinguishesWireRepresentations() throws Exception {
        // Given
        String wire = Files.readString(Path.of("../../docs/events/fixtures/order-accepted.json"),
                StandardCharsets.UTF_8).replace("correlation-example-001", "相関-001");
        byte[] originalBytes = wire.getBytes(StandardCharsets.UTF_8);
        UUID fixtureEventId = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID fixtureOrderId = UUID.fromString("018f0000-0000-7000-8000-000000000001");
        BusinessKey fixtureKey = new BusinessKey("orderaccepted:018f0000-0000-7000-8000-000000000001");
        InboundEvent original = new InboundEvent(fixtureEventId, fixtureOrderId, 1, fixtureKey,
                PayloadHash.fromValidatedWireBytes(originalBytes), OrderEventType.ORDER_ACCEPTED, processedAt);
        InboundEvent replay = new InboundEvent(fixtureEventId, fixtureOrderId, 1, fixtureKey,
                PayloadHash.fromValidatedWireBytes(originalBytes.clone()), OrderEventType.ORDER_ACCEPTED,
                processedAt.plusSeconds(1));
        List<String> differentRepresentations = List.of(
                wire + " ",
                wire.replace("""
                        "schemaVersion": 1,
                          "eventId": "11111111-1111-4111-8111-111111111111"\
                        """, """
                        "eventId": "11111111-1111-4111-8111-111111111111",
                          "schemaVersion": 1\
                        """),
                wire.replace("相関-001", "\\u76f8\\u95a2-001"),
                wire.replace("\"reservedPoints\": 80", "\"reservedPoints\": 81"));
        // When・Then
        Assertions.assertThat(original.matchesEvidence(replay)).isTrue();
        for (String differentWire : differentRepresentations) {
            Assertions.assertThat(differentWire).isNotEqualTo(wire);
            InboundEvent conflict = new InboundEvent(fixtureEventId, fixtureOrderId, 1, fixtureKey,
                    PayloadHash.fromValidatedWireBytes(differentWire.getBytes(StandardCharsets.UTF_8)),
                    OrderEventType.ORDER_ACCEPTED, processedAt.plusSeconds(2));
            Assertions.assertThat(original.matchesEvidence(conflict)).isFalse();
        }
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
