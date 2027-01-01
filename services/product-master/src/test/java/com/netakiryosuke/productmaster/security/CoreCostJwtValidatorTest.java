package com.netakiryosuke.productmaster.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import org.assertj.core.api.Assertions;

class CoreCostJwtValidatorTest {
    private static final String ISSUER = "https://idp.example.invalid/realms/m2m";
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private final CoreCostJwtValidator validator =
            new CoreCostJwtValidator(ISSUER, Set.of("fixture-service-account"), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("登録済み機械主体と完全一致の権限を許可する")
    void acceptsExactServiceAccountAndScope() {
        // Given
        Jwt jwt = token(Map.of());

        // When
        OAuth2TokenValidatorResult result = validator.validate(jwt);

        // Then
        Assertions.assertThat(result.hasErrors()).isFalse();
    }

    @Test
    @DisplayName("他用途のclaimや混合audienceを拒否する")
    void rejectsForeignClaimsAndMixedAudience() {
        // Given
        List<Map<String, Object>> invalidClaims = List.of(
                Map.of("iss", "https://idp.example.invalid/realms/staff"),
                Map.of("iss", "https://idp.example.invalid/realms/customer"),
                Map.of("azp", "ec-psp"),
                Map.of("sub", "another-account"),
                Map.of("aud", List.of("product-api")),
                Map.of("aud", List.of("product-internal", "product-api")),
                Map.of("scope", "core.cost.read product.cost.read"),
                Map.of("scope", "core.cost.read.other"),
                Map.of("scope", List.of("core.cost.read")),
                Map.of("typ", "ID"));

        // When
        List<OAuth2TokenValidatorResult> results = invalidClaims.stream().map(claims -> validator.validate(token(claims))).toList();

        // Then
        Assertions.assertThat(results).allMatch(result -> result.hasErrors());
    }

    @Test
    @DisplayName("時刻の不正を猶予なく拒否する")
    void rejectsTemporalViolationsWithoutSkew() {
        // Given
        List<Map<String, Object>> invalidClaims = List.of(
                Map.of("iat", NOW.plusSeconds(1)),
                Map.of("exp", NOW),
                Map.of("exp", NOW.plusSeconds(300)),
                Map.of("nbf", NOW.plusSeconds(1)));

        // When
        List<OAuth2TokenValidatorResult> results = invalidClaims.stream().map(claims -> validator.validate(token(claims))).toList();

        // Then
        Assertions.assertThat(results).allMatch(result -> result.hasErrors());
    }

    @Test
    @DisplayName("許可リストから削除された主体の既発行tokenを拒否する")
    void rejectsPreviouslyValidTokenAfterAllowlistRemoval() {
        // Given
        CoreCostJwtValidator revoked = new CoreCostJwtValidator(ISSUER, Set.of(), Clock.fixed(NOW, ZoneOffset.UTC));

        // When
        OAuth2TokenValidatorResult result = revoked.validate(token(Map.of()));

        // Then
        Assertions.assertThat(result.hasErrors()).isTrue();
    }

    private Jwt token(Map<String, Object> overrides) {
        return Jwt.withTokenValue("fixture").header("alg", "RS256")
                .issuer(ISSUER).subject("fixture-service-account")
                .audience(List.of("product-internal"))
                .issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(299))
                .claim("typ", "Bearer").claim("azp", "core-product-cost")
                .claim("scope", "core.cost.read")
                .claims(claims -> claims.putAll(overrides)).build();
    }
}
