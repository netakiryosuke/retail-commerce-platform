package com.netakiryosuke.core.infrastructure.serialization;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import java.nio.file.Files;
import java.nio.file.Path;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

class OrderEventSchemaDependencyTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(OrderEventSchemaDependencyTest.class);

    @Test
    @DisplayName("実行時Jackson 3のバージョンを検証しYAML実装が存在しないことを確認する")
    void verifiesJsonOnlyClasspath() {
        // Given
        JsonMapper mapper = JsonMapper.builder().build();
        // When
        String jacksonVersion = mapper.version().toString();
        // Then
        Assertions.assertThat(jacksonVersion).startsWith("3.");
        Assertions.assertThat(JsonMapper.class.getClassLoader()
                .getResource("tools/jackson/dataformat/yaml/YAMLMapper.class")).isNull();
        LOGGER.info("Resolved Jackson databind version: {}; YAML mapper absent", jacksonVersion);
    }

    @Test
    @DisplayName("共有のDraft 2020-12契約で既存の出荷正例を検証できる")
    void validatesSharedSchema() throws Exception {
        // Given
        Path events = Path.of("../../docs/events");
        String schemaData = Files.readString(events.resolve("order-event.v1.schema.json"));
        String fixture = Files.readString(events.resolve("fixtures/order-shipped.json"));
        Schema schema = SchemaRegistry.withDialect(Dialects.getDraft202012()).getSchema(schemaData, InputFormat.JSON);
        // When
        boolean valid = schema.validate(fixture, InputFormat.JSON, context ->
                context.executionConfig(config -> config.formatAssertionsEnabled(true))).isEmpty();
        // Then
        Assertions.assertThat(valid).isTrue();
    }

    @Test
    @DisplayName("共有契約は欠損フィールドを許容しない")
    void rejectsInvalidEnvelope() throws Exception {
        // Given
        String schemaData = Files.readString(Path.of("../../docs/events/order-event.v1.schema.json"));
        Schema schema = SchemaRegistry.withDialect(Dialects.getDraft202012()).getSchema(schemaData, InputFormat.JSON);
        // When
        boolean valid = schema.validate("{}", InputFormat.JSON, context ->
                context.executionConfig(config -> config.formatAssertionsEnabled(true))).isEmpty();
        // Then
        Assertions.assertThat(valid).isFalse();
    }
}
