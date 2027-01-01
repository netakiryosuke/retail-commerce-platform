package com.netakiryosuke.member.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

class CustomerJwtValidatorTest {
    private static final String ISSUER = "https://id.example.test/realms/customer";
    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
    private final CustomerJwtValidator validator = new CustomerJwtValidator(ISSUER, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("顧客Realm・専用audience・storefrontのBearer tokenを許可する")
    void validCustomer() {
        // Given
        Jwt jwt = token(ISSUER, "member-api", "storefront", "Bearer", NOW.minusSeconds(30), NOW.plusSeconds(60));
        // When
        OAuth2TokenValidatorResult result = validator.validate(jwt);
        // Then
        Assertions.assertThat(result.hasErrors()).isFalse();
    }

    @Test
    @DisplayName("別issuer・audience・client・ID tokenを拒否する")
    void rejectsOtherTokenBoundaries() {
        // Given
        List<Jwt> invalid = List.of(
                token("https://id.example.test/realms/staff", "member-api", "storefront", "Bearer", NOW.minusSeconds(30), NOW.plusSeconds(60)),
                token(ISSUER, "member-admin-api", "storefront", "Bearer", NOW.minusSeconds(30), NOW.plusSeconds(60)),
                token(ISSUER, "member-api", "member-admin", "Bearer", NOW.minusSeconds(30), NOW.plusSeconds(60)),
                token(ISSUER, "member-api", "storefront", "ID", NOW.minusSeconds(30), NOW.plusSeconds(60)));
        // When
        List<OAuth2TokenValidatorResult> results = invalid.stream().map(validator::validate).toList();
        // Then
        Assertions.assertThat(results).allSatisfy(result -> Assertions.assertThat(result.hasErrors()).isTrue());
    }

    @Test
    @DisplayName("期限切れと未来発行のtokenを拒否する")
    void rejectsInvalidTime() {
        // Given
        List<Jwt> invalid = List.of(
                token(ISSUER, "member-api", "storefront", "Bearer", NOW.minusSeconds(30), NOW.minusSeconds(1)),
                token(ISSUER, "member-api", "storefront", "Bearer", NOW.plusSeconds(10), NOW.plusSeconds(60)));
        // When
        List<OAuth2TokenValidatorResult> results = invalid.stream().map(validator::validate).toList();
        // Then
        Assertions.assertThat(results).allSatisfy(result -> Assertions.assertThat(result.hasErrors()).isTrue());
    }

    @Test
    @DisplayName("sid欠落・空白・長さ超過、openid/email欠落、未来nbfを拒否する")
    void missingIdentityOrScopes() {
        // Given
        Jwt valid = token(ISSUER, "member-api", "storefront", "Bearer", NOW.minusSeconds(30), NOW.plusSeconds(60));
        List<Jwt> invalid = List.of(
                Jwt.withTokenValue("synthetic").headers(headers -> headers.putAll(valid.getHeaders()))
                        .claims(claims -> {
                            claims.putAll(valid.getClaims());
                            claims.remove("sid");
                        }).build(),
                copyWithClaim(valid, "sid", " "),
                copyWithClaim(valid, "sid", "x".repeat(1025)),
                copyWithClaim(valid, "scope", "openid member.read"),
                copyWithClaim(valid, "scope", "email member.read"),
                copyWithClaim(valid, "nbf", NOW.plusSeconds(10)));
        // When
        List<OAuth2TokenValidatorResult> results = invalid.stream().map(validator::validate).toList();
        // Then
        Assertions.assertThat(results).allSatisfy(result -> Assertions.assertThat(result.hasErrors()).isTrue());
    }

    private Jwt copyWithClaim(Jwt original, String name, Object value) {
        return Jwt.withTokenValue("synthetic").headers(headers -> headers.putAll(original.getHeaders()))
                .claims(claims -> claims.putAll(original.getClaims()))
                .claim(name, value).build();
    }

    private Jwt token(String issuer, String audience, String client, String type, Instant issuedAt, Instant expiresAt) {
        return Jwt.withTokenValue("synthetic-token")
                .header("alg", "RS256")
                .issuer(issuer)
                .subject("fixture-subject")
                .audience(List.of(audience))
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("azp", client)
                .claim("typ", type)
                .claim("sid", "fixture-session")
                .claim("scope", "openid email member.read")
                .build();
    }
}
