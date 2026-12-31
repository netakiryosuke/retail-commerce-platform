package com.netakiryosuke.member.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
        var result = validator.validate(jwt);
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
        // When / Then
        Assertions.assertThat(invalid).allSatisfy(jwt -> Assertions.assertThat(validator.validate(jwt).hasErrors()).isTrue());
    }

    @Test
    @DisplayName("期限切れと未来発行のtokenを拒否する")
    void rejectsInvalidTime() {
        // Given
        List<Jwt> invalid = List.of(
                token(ISSUER, "member-api", "storefront", "Bearer", NOW.minusSeconds(30), NOW.minusSeconds(1)),
                token(ISSUER, "member-api", "storefront", "Bearer", NOW.plusSeconds(10), NOW.plusSeconds(60)));
        // When / Then
        Assertions.assertThat(invalid).allSatisfy(jwt -> Assertions.assertThat(validator.validate(jwt).hasErrors()).isTrue());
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
                .claim("scope", "openid email member.read")
                .build();
    }
}
