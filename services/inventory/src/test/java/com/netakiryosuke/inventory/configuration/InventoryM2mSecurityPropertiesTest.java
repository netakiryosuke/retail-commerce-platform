package com.netakiryosuke.inventory.configuration;

import java.net.URI;
import java.time.Clock;
import java.util.Set;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.env.MockEnvironment;

@ExtendWith(OutputCaptureExtension.class)
class InventoryM2mSecurityPropertiesTest {
    @Test
    @DisplayName("固定m2m issuerからJWKSのURIを決め、設定の主体を文字列へ出さない")
    void fixesJwksEndpointAndRedactsConfiguration() {
        // Given
        InventoryM2mSecurityProperties properties = new InventoryM2mSecurityProperties(
                true, "https://issuer.example/realms/m2m", Set.of("fixture-subject"));
        // When・Then
        Assertions.assertThat(properties.jwkSetUri())
                .isEqualTo(URI.create("https://issuer.example/realms/m2m/protocol/openid-connect/certs"));
        Assertions.assertThat(properties.toString()).doesNotContain("issuer.example", "fixture-subject");
        Assertions.assertThat(new InventoryM2mSecurityProperties(false, null, null).subjects()).isEmpty();
    }

    @Test
    @DisplayName("未設定時は無効、構成の型違反は値と原因を含まない固定例外にする")
    void bindsSettingsWithoutExposingValues() {
        // Given
        MockEnvironment invalid = new MockEnvironment()
                .withProperty("inventory.security.ec-m2m.enabled", "fixture-private-flag");
        // When・Then
        Assertions.assertThat(InventoryM2mSecurityProperties.bind(new MockEnvironment()).enabled()).isFalse();
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> InventoryM2mSecurityProperties.bind(invalid))
                .withMessage("Inventory M2M security configuration is invalid").withNoCause();
    }

    @Test
    @DisplayName("起動時の設定バインド失敗ログに不正な設定値を出さない")
    void startupBindingFailureIsRedacted(CapturedOutput output) {
        // Given
        SpringApplication application = new SpringApplication(StartupFixture.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setLogStartupInfo(false);
        // When・Then
        Assertions.assertThatThrownBy(() -> {
            try (ConfigurableApplicationContext context = application.run(
                    "--inventory.security.ec-m2m.enabled=fixture-private-flag")) {
                Assertions.assertThat(context.isActive()).isTrue();
            }
        }).isInstanceOf(RuntimeException.class);
        Assertions.assertThat(output.getAll()).contains("Inventory M2M security configuration is invalid")
                .doesNotContain("fixture-private-flag");
    }

    @Test
    @DisplayName("有効化時の未設定・別Realm・非HTTPS外部接続・認証情報付きissuerを拒否する")
    void rejectsInvalidIssuerConfiguration() {
        // Given
        Set<String> subjects = Set.of("fixture-subject");
        // When・Then
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new InventoryM2mSecurityProperties(true, null, subjects));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new InventoryM2mSecurityProperties(
                true, "https://issuer.example/realms/staff", subjects));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new InventoryM2mSecurityProperties(
                true, "http://issuer.example/realms/m2m", subjects));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new InventoryM2mSecurityProperties(
                true, "https://fixture@issuer.example/realms/m2m", subjects));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new InventoryM2mSecurityProperties(
                true, "https://issuer.example/realms/m2m?fixture=1", subjects));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new InventoryM2mSecurityProperties(
                true, "https://issuer.example/realms/m2m", Set.of(" ")));
    }

    @Configuration(proxyBeanMethods = false)
    @Import(InventoryM2mTokenPolicy.class)
    static class StartupFixture {
        @Bean
        Clock fixtureClock() {
            return Clock.systemUTC();
        }
    }
}
