package com.netakiryosuke.inventory.configuration;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.mock.env.MockEnvironment;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class InventoryM2mTokenPolicyTest {
    private static final String ISSUER = "https://issuer.example/realms/m2m";
    private static final String SUBJECT = "fixture-subject";
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InventoryM2mTokenPolicy policy = new InventoryM2mTokenPolicy(
            environment(true, SUBJECT), CLOCK);

    @Test
    @DisplayName("専用client・主体・audience・scopeに対し最大5分ちょうどのtokenを受理する")
    void acceptsExactIdentityAndLifetime() {
        // Given
        Jwt jwt = token(Map.of(), NOW, NOW.plusSeconds(300));
        // When
        InventoryM2mAuthentication authentication = policy.authenticate(jwt);
        // Then
        Assertions.assertThat(policy.validate(jwt).hasErrors()).isFalse();
        Assertions.assertThat(authentication.isAuthenticated()).isTrue();
        Assertions.assertThat(authentication.getAuthorities()).extracting("authority")
                .containsExactly("SCOPE_ec.inventory.read");
        Assertions.assertThat(authentication.getCredentials()).isEmpty();
        Assertions.assertThat(authentication.toString()).doesNotContain(SUBJECT, "fixture-token");
    }

    @Test
    @DisplayName("issuer・client・主体・audience・種別・scopeの不一致を拒否する")
    void rejectsUnapprovedIdentityClaims() {
        // Given
        List<Map<String, Object>> mismatches = List.of(
                Map.of("iss", "https://issuer.example/realms/staff"),
                Map.of("azp", "admin"),
                Map.of("sub", "other-subject"),
                Map.of("aud", List.of("inventory-api", "product-internal")),
                Map.of("aud", List.of("product-internal")),
                Map.of("typ", "ID"),
                Map.of("scope", "inventory.read"),
                Map.of("scope", "ec.inventory.read ec.inventory.reserve"),
                Map.of("scope", "ec.inventory.*"),
                Map.of("scope", "", "resource_access", Map.of("inventory-api", Map.of("roles", List.of("inventory.read")))));
        // When・Then
        for (Map<String, Object> mismatch : mismatches) {
            Assertions.assertThat(policy.validate(token(mismatch, NOW, NOW.plusSeconds(60))).hasErrors()).isTrue();
        }
    }

    @Test
    @DisplayName("期限切れ・未来の発行時刻・最大寿命超過と未開始tokenを拒否する")
    void rejectsInvalidTimeBounds() {
        // Given
        List<Jwt> invalid = List.of(
                token(Map.of(), NOW.minusSeconds(60), NOW),
                token(Map.of(), NOW.plusSeconds(1), NOW.plusSeconds(60)),
                token(Map.of(), NOW, NOW.plusSeconds(301)),
                token(Map.of("nbf", NOW.plusSeconds(1)), NOW, NOW.plusSeconds(60)));
        // When・Then
        for (Jwt jwt : invalid) {
            Assertions.assertThat(policy.validate(jwt).hasErrors()).isTrue();
        }
        Assertions.assertThat(policy.validate(token(Map.of("nbf", NOW), NOW, NOW.plusSeconds(60))).hasErrors()).isFalse();
    }

    @Test
    @DisplayName("無効化またはallowlist削除は既存tokenも拒否する")
    void deniesDisabledAndUnlistedTokens() {
        // Given
        Jwt jwt = token(Map.of(), NOW, NOW.plusSeconds(60));
        InventoryM2mTokenPolicy disabled = new InventoryM2mTokenPolicy(
                environment(false, null), CLOCK);
        InventoryM2mTokenPolicy revoked = new InventoryM2mTokenPolicy(
                environment(true, null), CLOCK);
        // When・Then
        Assertions.assertThat(disabled.validate(jwt).hasErrors()).isTrue();
        Assertions.assertThat(revoked.validate(jwt).hasErrors()).isTrue();
    }

    private static MockEnvironment environment(boolean enabled, String subject) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("inventory.security.ec-m2m.enabled", Boolean.toString(enabled))
                .withProperty("inventory.security.ec-m2m.issuer", ISSUER);
        if (subject != null) {
            environment.withProperty("inventory.security.ec-m2m.subjects[0]", subject);
        }
        return environment;
    }

    private static Jwt token(Map<String, Object> overrides, Instant issuedAt, Instant expiresAt) {
        return Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .issuer(ISSUER).subject(SUBJECT).audience(List.of("inventory-api"))
                .issuedAt(issuedAt).expiresAt(expiresAt).claim("azp", "ec-inventory")
                .claim("typ", "Bearer").claim("scope", "ec.inventory.read")
                .claims(claims -> claims.putAll(overrides)).build();
    }
}
