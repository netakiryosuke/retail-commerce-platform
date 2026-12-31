package com.netakiryosuke.ec.infrastructure.configuration;

import java.time.Duration;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OutboxPublisherPropertiesTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(BindingConfiguration.class);

    @Test
    @DisplayName("application.ymlの既定topicとACK待機時間を型付きで束縛する")
    void bindsDefaults() {
        // Given
        ApplicationContextRunner defaults = runner;

        // When・Then
        defaults.run(context -> {
            OutboxPublisherProperties properties = context.getBean(OutboxPublisherProperties.class);
            Assertions.assertThat(properties.topic()).isEqualTo("retail.ec.order-events.v1");
            Assertions.assertThat(properties.ackTimeout()).isEqualTo(Duration.ofSeconds(40));
        });
    }

    @Test
    @DisplayName("topicとACK待機時間を有効な運用設定で上書きできる")
    void bindsOverrides() {
        // Given
        ApplicationContextRunner overrides = runner.withPropertyValues(
                "ec.outbox.topic=retail.ec.fixture-orders.v1", "ec.outbox.ack-timeout=1500ms");

        // When・Then
        overrides.run(context -> {
            OutboxPublisherProperties properties = context.getBean(OutboxPublisherProperties.class);
            Assertions.assertThat(properties.topic()).isEqualTo("retail.ec.fixture-orders.v1");
            Assertions.assertThat(properties.ackTimeout()).isEqualTo(Duration.ofMillis(1500));
        });
    }

    @Test
    @DisplayName("処理権期限未満の正のACK待機時間は許容する")
    void acceptsLeaseBoundary() {
        // Given
        ApplicationContextRunner override = runner.withPropertyValues("ec.outbox.ack-timeout=119999ms");

        // When・Then
        override.run(context -> {
            OutboxPublisherProperties properties = context.getBean(OutboxPublisherProperties.class);
            Assertions.assertThat(properties.ackTimeout()).isEqualTo(Duration.ofMillis(119999));
        });
    }

    @Test
    @DisplayName("空topicおよび処理権以上・非正のACK待機時間を束縛時に拒否する")
    void rejectsInvalidProperties() {
        // Given
        String[] invalid = {"ec.outbox.topic=", "ec.outbox.ack-timeout=0ms",
                "ec.outbox.ack-timeout=-1s", "ec.outbox.ack-timeout=120s", "ec.outbox.ack-timeout=121s"};

        // When・Then
        for (String value : invalid) {
            runner.withPropertyValues(value).run(context ->
                    Assertions.assertThat(context.getStartupFailure()).isNotNull()
                            .hasRootCauseInstanceOf(BindValidationException.class));
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OutboxPublisherProperties.class)
    static class BindingConfiguration {
    }
}
