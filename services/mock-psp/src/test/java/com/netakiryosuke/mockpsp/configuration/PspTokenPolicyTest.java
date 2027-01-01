package com.netakiryosuke.mockpsp.configuration;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class PspTokenPolicyTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final String SCOPE = "psp.authorization.read";
    private final PspTokenPolicy policy = new PspTokenPolicy(
            new PspSecurityProperties(true, ISSUER, ISSUER + "/protocol/openid-connect/certs", "fixture-sub", "fixture-merchant"),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("機械主体の商店は外部merchant claimによらず固定する")
    void fixedMerchant() {
        // Given
        Jwt token = valid().claim("merchantId", "other-merchant").build();
        // When
        PspAuthentication authentication = policy.authenticate(token);
        // Then
        Assertions.assertThat(authentication.getPrincipal()).isEqualTo("fixture-merchant");
        Assertions.assertThat(authentication.getCredentials()).isEmpty();
        Assertions.assertThat(authentication.getAuthorities()).extracting("authority").containsExactly("SCOPE_" + SCOPE);
    }

    @Test
    @DisplayName("設定値・認証主体・詳細を文字列表現に出さない")
    void redactsIdentity() {
        // Given
        PspSecurityProperties properties = new PspSecurityProperties(true, ISSUER,
                ISSUER + "/protocol/openid-connect/certs", "fixture-sub", "fixture-merchant");
        PspAuthentication authentication = policy.authenticate(valid().build());
        authentication.setDetails("fixture-sensitive-details");
        // When
        String renderedProperties = properties.toString();
        String renderedAuthentication = authentication.toString();
        // Then
        Assertions.assertThat(renderedProperties).doesNotContain(ISSUER, "fixture-sub", "fixture-merchant");
        Assertions.assertThat(renderedAuthentication).doesNotContain("fixture-merchant", "fixture-sensitive-details", "fixture-token");
    }

    @Test
    @DisplayName("誤った主体・種別・audience・claim型・scopeは認証できない")
    void rejectsIncorrectIdentity() {
        // Given
        List<Jwt> invalid = List.of(
                valid().issuer("https://example.invalid/realms/customer").build(),
                valid().claim("azp", "other-client").build(),
                valid().claim("sub", "other-sub").build(),
                valid().claim("sub", 1).build(),
                valid().claim("typ", "ID").build(),
                valid().audience(List.of("psp-api", "other-api")).build(),
                valid().audience(List.of("other-api")).build(),
                valid().claim("scope", List.of(SCOPE)).build(),
                valid().claim("scope", "psp.authorization.*").build(),
                valid().claim("scope", SCOPE + " profile").build(),
                valid().claim("scope", " ").claim("roles", List.of(SCOPE)).build(),
                valid().header("alg", "HS256").build());
        // When
        List<Boolean> results = invalid.stream().map(token -> policy.validate(token).hasErrors()).toList();
        // Then
        Assertions.assertThat(results).containsOnly(true);
    }

    @Test
    @DisplayName("5分上限や期限境界をclock skewなしで検証する")
    void rejectsIncorrectTime() {
        // Given
        List<Jwt> tokens = List.of(
                valid().issuedAt(NOW.minusSeconds(299)).expiresAt(NOW.plusSeconds(1)).build(),
                valid().issuedAt(NOW.minusSeconds(300)).expiresAt(NOW.plusSeconds(1)).build(),
                valid().expiresAt(NOW).build(), valid().issuedAt(NOW.plusSeconds(1)).build(),
                valid().notBefore(NOW.plusSeconds(1)).build());
        // When
        List<Boolean> results = tokens.stream().map(token -> policy.validate(token).hasErrors()).toList();
        // Then
        Assertions.assertThat(results).containsExactly(false, true, true, true, true);
    }

    @Test
    @DisplayName("機械主体allowlistを無効にすると既発行tokenも拒否する")
    void revokedAllowlist() {
        // Given
        PspTokenPolicy disabled = new PspTokenPolicy(new PspSecurityProperties(false, null, null, null, null),
                Clock.fixed(NOW, ZoneOffset.UTC));
        // When
        boolean rejected = disabled.validate(valid().build()).hasErrors();
        // Then
        Assertions.assertThat(rejected).isTrue();
    }

    private static Jwt.Builder valid() {
        return Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .issuer(ISSUER).subject("fixture-sub").audience(List.of("psp-api"))
                .claim("azp", "ec-psp").claim("typ", "Bearer").claim("scope", SCOPE)
                .issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(299));
    }
}
