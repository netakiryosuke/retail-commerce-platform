package com.netakiryosuke.inventory.configuration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryM2mRawClaimsTest {
    @Test
    @DisplayName("正規の文字列と整数時刻だけを許容し任意のnbf欠損を区別する")
    void validatesRawClaimTypes() {
        // Given
        Map<String, Object> claims = new HashMap<>(Map.of(
                "iss", "https://issuer.example/realms/m2m",
                "azp", "ec-inventory",
                "sub", "fixture-subject",
                "typ", "Bearer",
                "scope", "ec.inventory.read",
                "aud", List.of("inventory-api"),
                "iat", 1798761600L,
                "exp", 1798761900L));
        // When・Then
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isTrue();
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://other.example/realms/m2m")).isFalse();
        claims.put("aud", "inventory-api");
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isTrue();
        claims.put("aud", List.of("inventory-api", "inventory-api"));
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isFalse();
        claims.put("aud", List.of("inventory-api", "other-api"));
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isFalse();
        claims.put("aud", "inventory-api");
        claims.put("sub", 42);
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isFalse();
        claims.put("sub", "fixture-subject");
        claims.put("nbf", null);
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isFalse();
        claims.put("nbf", 1798761600L);
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isTrue();
        claims.put("scope", List.of("ec.inventory.read"));
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isFalse();
        claims.put("scope", "ec.inventory.read");
        claims.put("iat", "1798761600");
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isFalse();
        claims.put("iat", 1798761600L);
        claims.put("exp", Long.MAX_VALUE);
        Assertions.assertThat(InventoryM2mRawClaims.valid(claims, "https://issuer.example/realms/m2m")).isFalse();
    }
}
