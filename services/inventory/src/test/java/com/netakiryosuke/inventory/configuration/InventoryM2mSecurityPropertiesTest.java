package com.netakiryosuke.inventory.configuration;

import java.net.URI;
import java.util.Set;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
}
