package com.netakiryosuke.productmaster.configuration;

import com.netakiryosuke.productmaster.application.port.ProductIdGenerator;
import com.netakiryosuke.productmaster.infrastructure.identity.UuidV7ProductIdGenerator;
import java.time.Clock;
import java.time.ZoneId;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class ProductClockConfigurationTest {
    @Test
    @DisplayName("本番Clockは日本標準時で採番アダプターをコンポーネント登録できる")
    void clockAndGeneratorBeans() {
        // Given
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(ProductClockConfiguration.class);
            context.scan("com.netakiryosuke.productmaster.infrastructure.identity");
            // When
            context.refresh();
            // Then
            Assertions.assertThat(context.getBeansOfType(Clock.class)).hasSize(1);
            Assertions.assertThat(context.getBean(Clock.class).getZone()).isEqualTo(ZoneId.of("Asia/Tokyo"));
            Assertions.assertThat(context.getBeansOfType(ProductIdGenerator.class)).hasSize(1);
            Assertions.assertThat(context.getBean(ProductIdGenerator.class)).isInstanceOf(UuidV7ProductIdGenerator.class);
        }
    }
}
