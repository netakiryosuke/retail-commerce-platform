package com.netakiryosuke.core.infrastructure.consumer;

import com.netakiryosuke.core.application.service.SalesApplicationService;
import com.netakiryosuke.core.domain.event.ShipmentEvent;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import com.netakiryosuke.core.infrastructure.serialization.ShipmentEventDecoder;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

class ShipmentEventConsumerTest {
    private static final String TOPIC = "retail.ec.order-events.v1";
    private static final String ORDER_ID = "018f0000-0000-7000-8000-000000000001";
    private final SalesApplicationService sales = Mockito.mock(SalesApplicationService.class);
    private final ShipmentEventConsumer consumer = new ShipmentEventConsumer(new ShipmentEventDecoder(), sales);

    @Test
    @DisplayName("配布schemaは正本とバイト単位で同一")
    void bundledSchemaMatchesSource() throws Exception {
        // Given
        byte[] source = Files.readAllBytes(Path.of("../../docs/events/order-event.v1.schema.json"));
        // When
        byte[] bundled;
        try (InputStream stream = ShipmentEventDecoder.class.getResourceAsStream("/events/order-event.v1.schema.json")) {
            bundled = stream.readAllBytes();
        }
        // Then
        Assertions.assertThat(bundled).isEqualTo(source);
    }

    @Test
    @DisplayName("元バイトの証跡・出荷明細・再送がApplicationServiceへ同一のDomain値で到達する")
    void forwardsSameEvidenceOnReplay() throws Exception {
        // Given
        byte[] wire = fixture("order-shipped.json");
        ConsumerRecord<byte[], byte[]> first = record(TOPIC, bytes(ORDER_ID), wire);
        ConsumerRecord<byte[], byte[]> replay = record(TOPIC, bytes(ORDER_ID), wire);
        replay.headers().add("replayAttempt", bytes("1"));
        replay.headers().add("eventType", bytes("OrderCancelled"));
        ArgumentCaptor<ShipmentEvent> events = ArgumentCaptor.forClass(ShipmentEvent.class);
        // When
        consumer.consume(first);
        consumer.consume(replay);
        // Then
        Mockito.verify(sales, Mockito.times(2)).postShipment(events.capture());
        Assertions.assertThat(events.getAllValues().getFirst()).isEqualTo(events.getAllValues().getLast());
        ShipmentEvent event = events.getValue();
        Assertions.assertThat(event.payloadHash()).isEqualTo(PayloadHash.fromValidatedWireBytes(wire));
        Assertions.assertThat(event.amounts().chargeAmount()).isEqualTo(1300);
        Assertions.assertThat(event.lines()).hasSize(2);
        Assertions.assertThat(event.orderId().toString()).isEqualTo(ORDER_ID);
    }

    @Test
    @DisplayName("0pt正例の予約なしの既存契約を保持する")
    void forwardsZeroPointFixture() throws Exception {
        // Given
        byte[] wire = fixture("order-shipped-zero-points.json");
        ArgumentCaptor<ShipmentEvent> events = ArgumentCaptor.forClass(ShipmentEvent.class);
        // When
        consumer.consume(record(TOPIC, bytes("018f0000-0000-7000-8000-000000000011"), wire));
        // Then
        Mockito.verify(sales).postShipment(events.capture());
        Assertions.assertThat(events.getValue().pointReservationId()).isNull();
        Assertions.assertThat(events.getValue().amounts().discountAmount()).isZero();
        Assertions.assertThat(events.getValue().payloadHash()).isEqualTo(PayloadHash.fromValidatedWireBytes(wire));
    }

    @Test
    @DisplayName("同一eventIdの異なるwireバイトは異なる証跡としてApplicationServiceに到達する")
    void preservesChangedWireEvidence() throws Exception {
        // Given
        byte[] wire = fixture("order-shipped.json");
        byte[] changed = bytes(new String(wire, StandardCharsets.UTF_8) + "\n");
        ArgumentCaptor<ShipmentEvent> events = ArgumentCaptor.forClass(ShipmentEvent.class);
        // When
        consumer.consume(record(TOPIC, bytes(ORDER_ID), wire));
        consumer.consume(record(TOPIC, bytes(ORDER_ID), changed));
        // Then
        Mockito.verify(sales, Mockito.times(2)).postShipment(events.capture());
        Assertions.assertThat(events.getAllValues().getFirst().eventId()).isEqualTo(events.getValue().eventId());
        Assertions.assertThat(events.getAllValues().getFirst().payloadHash()).isNotEqualTo(events.getValue().payloadHash());
    }

    @Test
    @DisplayName("不正topic/key/UTF8/JSON重複キー・余分なJSON・未承認の型やscopeを計上しない")
    void rejectsInvalidWire() throws Exception {
        // Given
        String wire = new String(fixture("order-shipped.json"), StandardCharsets.UTF_8);
        byte[] valid = bytes(wire);
        byte[] invalidUtf8 = Arrays.copyOf(valid, valid.length + 1);
        invalidUtf8[valid.length] = (byte) 0xff;
        // When・Then
        rejects(record("other-topic", bytes(ORDER_ID), valid));
        rejects(record(TOPIC, bytes("018f0000-0000-7000-8000-000000000002"), valid));
        rejects(record(TOPIC, null, valid));
        rejects(record(TOPIC, bytes(ORDER_ID), invalidUtf8));
        rejects(record(TOPIC, bytes(ORDER_ID), null));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace("\"schemaVersion\": 1", "\"schemaVersion\": 1, \"schemaVersion\": 1"))));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire + "{}")));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace("\"schemaVersion\": 1", "\"schemaVersion\": 1.0"))));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace("\"quantity\": 1", "\"quantity\": 1.0"))));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace(ORDER_ID, "018F0000-0000-7000-8000-000000000001"))));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace("\"source\": \"ec\"", "\"source\": \"unknown\""))));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace("\"JPY\"", "\"USD\""))));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace("\"earnedPoints\": 9", "\"earnedPoints\": 9007199254740992"))));
        rejects(record(TOPIC, bytes(ORDER_ID), bytes(wire.replace("\"pointDiscountAmount\": 80", "\"pointDiscountAmount\": 81"))));
        rejects(record(TOPIC, bytes(ORDER_ID), fixture("order-accepted.json")));
        Mockito.verifyNoInteractions(sales);
    }

    private void rejects(ConsumerRecord<byte[], byte[]> input) {
        Assertions.assertThatThrownBy(() -> consumer.consume(input)).isInstanceOf(IllegalArgumentException.class);
    }

    private byte[] fixture(String name) throws Exception {
        return Files.readAllBytes(Path.of("../../docs/events/fixtures", name));
    }

    private byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private ConsumerRecord<byte[], byte[]> record(String topic, byte[] key, byte[] value) {
        return new ConsumerRecord<>(topic, 0, 1, key, value);
    }
}
