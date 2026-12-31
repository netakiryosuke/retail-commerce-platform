package com.netakiryosuke.ec.infrastructure.serialization;

import com.netakiryosuke.ec.domain.event.OrderEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class OrderEventJsonEncoderTest {
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final OrderEventJsonEncoder encoder = new OrderEventJsonEncoder();

    @Test
    @DisplayName("共有正例6件のwire項目を維持し、EC新規採番と正本操作キーだけを使用する")
    void matchesSharedFixtures() throws Exception {
        // Given
        List<Fixture> fixtures = List.of(
                new Fixture("order-accepted", new OrderEvent(UUID.fromString("018f0000-0000-7000-8000-000000000040"),
                UUID.fromString("018f0000-0000-7000-8000-000000000001"), UUID.fromString("018f0000-0000-7000-8000-000000000002"), 1,
                Instant.parse("2026-12-30T10:00:00Z"), "correlation-example-001",
                new OrderEvent.Accepted(UUID.fromString("018f0000-0000-7000-8000-000000000003"), UUID.fromString("55555555-5555-4555-8555-555555555555"), 80))),
                new Fixture("order-cancelled", new OrderEvent(UUID.fromString("018f0000-0000-7000-8000-000000000041"),
                UUID.fromString("018f0000-0000-7000-8000-000000000001"), UUID.fromString("018f0000-0000-7000-8000-000000000002"), 2,
                Instant.parse("2026-12-30T10:00:00Z"), "correlation-example-001",
                new OrderEvent.Cancelled("cancel-example-001", UUID.fromString("55555555-5555-4555-8555-555555555555"), 80))),
                new Fixture("order-shipped", new OrderEvent(UUID.fromString("018f0000-0000-7000-8000-000000000042"),
                UUID.fromString("018f0000-0000-7000-8000-000000000001"), UUID.fromString("018f0000-0000-7000-8000-000000000002"), 2,
                Instant.parse("2026-12-30T10:00:00Z"), "correlation-example-001",
                new OrderEvent.Shipped(UUID.fromString("018f0000-0000-7000-8000-000000000004"), UUID.fromString("55555555-5555-4555-8555-555555555555"), new OrderEvent.Amounts(1380, 80, 1300, 101, 1199), 9, "2026-v1", List.of(new OrderEvent.ShipmentLine(UUID.fromString("018f0000-0000-7000-8000-000000000006"), OrderEvent.LineType.PRODUCT, new OrderEvent.ProductReference(UUID.fromString("66666666-6666-4666-8666-666666666666"), "サンプル食品", UUID.fromString("77777777-7777-4777-8777-777777777777"), "食品"), 1, new OrderEvent.Amounts(1080, 80, 1000, 74, 926), 800, 80, 9),
                        new OrderEvent.ShipmentLine(UUID.fromString("018f0000-0000-7000-8000-000000000007"), OrderEvent.LineType.SHIPPING, null, 1, new OrderEvent.Amounts(300, 0, 300, 27, 273), 1000, 0, 0))))),
                new Fixture("return-refunded", new OrderEvent(UUID.fromString("018f0000-0000-7000-8000-000000000043"),
                UUID.fromString("018f0000-0000-7000-8000-000000000001"), UUID.fromString("018f0000-0000-7000-8000-000000000002"), 3,
                Instant.parse("2026-12-31T10:00:00Z"), "correlation-example-001",
                new OrderEvent.Refunded(UUID.fromString("018f0000-0000-7000-8000-000000000005"), UUID.fromString("018f0000-0000-7000-8000-000000000004"), new OrderEvent.Amounts(1080, 80, 1000, 74, 926), 80, 9, List.of(new OrderEvent.RefundLine(UUID.fromString("018f0000-0000-7000-8000-000000000006"), OrderEvent.LineType.PRODUCT, 1, 1, new OrderEvent.Amounts(1080, 80, 1000, 74, 926), 800, 80, 9))))),
                new Fixture("order-accepted-zero-points", new OrderEvent(UUID.fromString("018f0000-0000-7000-8000-000000000044"),
                UUID.fromString("018f0000-0000-7000-8000-000000000011"), UUID.fromString("018f0000-0000-7000-8000-000000000002"), 1,
                Instant.parse("2026-12-30T10:00:00Z"), "correlation-example-zero-points",
                new OrderEvent.Accepted(UUID.fromString("018f0000-0000-7000-8000-000000000012"), null, 0))),
                new Fixture("order-shipped-zero-points", new OrderEvent(UUID.fromString("018f0000-0000-7000-8000-000000000045"),
                UUID.fromString("018f0000-0000-7000-8000-000000000011"), UUID.fromString("018f0000-0000-7000-8000-000000000002"), 2,
                Instant.parse("2026-12-30T10:00:00Z"), "correlation-example-zero-points",
                new OrderEvent.Shipped(UUID.fromString("018f0000-0000-7000-8000-000000000014"), null, new OrderEvent.Amounts(1380, 0, 1380, 107, 1273), 10, "2026-v1", List.of(new OrderEvent.ShipmentLine(UUID.fromString("018f0000-0000-7000-8000-000000000015"), OrderEvent.LineType.PRODUCT, new OrderEvent.ProductReference(UUID.fromString("66666666-6666-4666-8666-666666666666"), "サンプル食品", UUID.fromString("77777777-7777-4777-8777-777777777777"), "食品"), 1, new OrderEvent.Amounts(1080, 0, 1080, 80, 1000), 800, 0, 10),
                        new OrderEvent.ShipmentLine(UUID.fromString("018f0000-0000-7000-8000-000000000016"), OrderEvent.LineType.SHIPPING, null, 1, new OrderEvent.Amounts(300, 0, 300, 27, 273), 1000, 0, 0)))))
        );
        // When
        List<JsonNode> actual = fixtures.stream()
                .map(fixture -> jsonMapper.readTree(encoder.encode(fixture.event())))
                .toList();
        // Then
        for (int index = 0; index < fixtures.size(); index++) {
            Fixture fixture = fixtures.get(index);
            ObjectNode expected = (ObjectNode) jsonMapper.readTree(Files.readString(
                    Path.of("../../docs/events/fixtures", fixture.name() + ".json")));
            // 既存fixtureの不透明キーはConsumer互換性の例なので、EC新規キーにだけ置き換えて比較する。
            expected.put("eventId", fixture.event().eventId().toString());
            expected.put("businessKey", fixture.event().businessKey());
            Assertions.assertThat(actual.get(index)).isEqualTo(expected);
        }
    }

    private record Fixture(
            String name,
            OrderEvent event
    ) {
    }
}
