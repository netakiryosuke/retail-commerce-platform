package com.netakiryosuke.productmaster.security;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class StaffProductClaimTest {
    private static final URI ISSUER = URI.create("https://idp.example.invalid/realms/staff");

    @Test
    @DisplayName("商品APIの原価閲覧と更新は互いのロールを代用しない")
    void separatesCostRoles() {
        // Given
        Jwt reader = token(Map.of());
        Jwt writer = token(Map.of("resource_access", productRoles(List.of("product.cost.write"))));

        // When・Then
        Assertions.assertThat(StaffProductClaim.COST_READ.matches(reader, ISSUER)).isTrue();
        Assertions.assertThat(StaffProductClaim.COST_WRITE.matches(reader, ISSUER)).isFalse();
        Assertions.assertThat(StaffProductClaim.COST_WRITE.matches(writer, ISSUER)).isTrue();
        Assertions.assertThat(StaffProductClaim.COST_READ.matches(writer, ISSUER)).isFalse();
    }

    @Test
    @DisplayName("別の発行元・主体不明・別クライアント・混合宛先・別種トークンを拒否する")
    void rejectsOtherTokenContexts() {
        // Given
        List<Map<String, Object>> invalidClaims = List.of(
                Map.of("iss", "https://other.example.invalid/realms/staff"),
                Map.of("iss", "https://idp.example.invalid/realms/customer"),
                Map.of("iss", "https://idp.example.invalid/realms/m2m"),
                Map.of("sub", " "),
                Map.of("typ", "ID"),
                Map.of("azp", "member-admin"),
                Map.of("azp", "core-product-cost"),
                Map.of("aud", List.of("product-internal")),
                Map.of("aud", List.of("product-api", "product-internal")));

        // When・Then
        for (Map<String, Object> claims : invalidClaims) {
            Assertions.assertThat(StaffProductClaim.COST_READ.matches(token(claims), ISSUER)).isFalse();
        }
    }

    @Test
    @DisplayName("scopeや他APIのロールで補完せず、不正なロール構造も拒否する")
    void rejectsMisplacedOrMalformedRoles() {
        // Given
        List<Object> invalidResources = List.of(
                Map.of(), Map.of("member-admin-api", Map.of("roles", List.of("product.cost.read"))),
                productRoles("product.cost.read"), productRoles(List.of("product.cost.read", 1)),
                productRoles(List.of("product.cost.read.extra")), productRoles(List.of()));

        // When・Then
        for (Object resources : invalidResources) {
            Jwt token = token(Map.of("resource_access", resources, "scope", "product.cost.read"));
            Assertions.assertThat(StaffProductClaim.COST_READ.matches(token, ISSUER)).isFalse();
        }
    }

    private static Map<String, Object> productRoles(Object roles) {
        return Map.of("product-api", Map.of("roles", roles));
    }

    private static Jwt token(Map<String, Object> overrides) {
        return Jwt.withTokenValue("fixture").header("alg", "RS256")
                .issuer(ISSUER.toString()).subject("synthetic-staff").audience(List.of("product-api"))
                .claim("typ", "Bearer").claim("azp", "admin")
                .claim("resource_access", productRoles(List.of("product.cost.read")))
                .claims(claims -> claims.putAll(overrides)).build();
    }
}
