package com.netakiryosuke.core.infrastructure.serialization;

import com.netakiryosuke.core.domain.event.ShipmentEvent;
import com.netakiryosuke.core.domain.event.ShipmentEventLine;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class ShipmentEventDecoder {
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final Schema schema = SchemaRegistry.withDialect(Dialects.getDraft202012(), builder ->
            builder.schemaLoader(loader -> loader.fetchRemoteResources(false)
                    .block(iri -> !Objects.equals(iri.getScheme(), "classpath"))))
            .getSchema(SchemaLocation.of("classpath:events/order-event.v1.schema.json"));

    public ShipmentEvent decode(byte[] key, byte[] value) {
        JsonNode root = parse(value);
        if (root == null || !schema.validate(root, OutputFormat.BOOLEAN, context ->
                context.executionConfig(config -> config.formatAssertionsEnabled(true)))
                || number(root, "schemaVersion") != 1
                || !Objects.equals(root.get("eventType").asString(), "OrderShipped")) {
            throw new IllegalArgumentException("Invalid shipment event wire contract");
        }
        UUID orderId = uuid(root, "orderId");
        if (!Objects.equals(utf8(key), orderId.toString())) {
            throw new IllegalArgumentException("Shipment Kafka key mismatch");
        }
        JsonNode payload = root.get("payload");
        List<ShipmentEventLine> lines = new ArrayList<>();
        for (JsonNode line : payload.get("lines")) {
            SaleLineType type = SaleLineType.valueOf(line.get("lineType").asString());
            ProductSnapshot product = type == SaleLineType.PRODUCT
                    ? new ProductSnapshot(uuid(line, "skuId"), uuid(line, "commonCategoryId"),
                        line.get("skuName").asString(), line.get("categoryName").asString())
                    : null;
            lines.add(new ShipmentEventLine(uuid(line, "lineId"), type, product,
                    number(line, "quantity"), amounts(line), number(line, "usedPoints"), number(line, "earnedPoints"),
                    Math.toIntExact(number(line, "taxRateBasisPoints"))));
        }
        return new ShipmentEvent(uuid(root, "eventId"), orderId, uuid(root, "memberId"),
                number(root, "orderSequence"), Instant.parse(root.get("occurredAt").asString()),
                new BusinessKey(root.get("businessKey").asString()), root.get("correlationId").asString(),
                PayloadHash.fromValidatedWireBytes(value), uuid(payload, "shipmentId"),
                payload.get("pointReservationId").isNull() ? null : uuid(payload, "pointReservationId"),
                amounts(payload), number(payload, "earnedPoints"), payload.get("earnRuleVersion").asString(), lines);
    }

    private JsonNode parse(byte[] bytes) {
        String decoded = utf8(bytes);
        if (decoded == null) {
            return null;
        }
        try {
            return mapper.readTree(decoded);
        } catch (JacksonException ignored) {
            return null;
        }
    }

    private String utf8(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ignored) {
            return null;
        }
    }

    private UUID uuid(JsonNode node, String name) {
        String wire = node.get(name).asString();
        UUID result = UUID.fromString(wire);
        if (!Objects.equals(result.toString(), wire)) {
            throw new IllegalArgumentException("Invalid canonical shipment identifier");
        }
        return result;
    }

    private long number(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IllegalArgumentException("Invalid shipment integer");
        }
        return value.longValue();
    }

    private LedgerAmounts amounts(JsonNode node) {
        return new LedgerAmounts(number(node, "grossAmount"), number(node, "pointDiscountAmount"),
                number(node, "netSalesAmount"), number(node, "taxAmount"), number(node, "chargeAmount"));
    }
}
