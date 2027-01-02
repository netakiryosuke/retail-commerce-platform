package com.netakiryosuke.productmaster.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import tools.jackson.databind.json.JsonMapper;

class StaffProductJwtDecoderTest {
    private static final URI ISSUER = URI.create("https://staff-fixture.invalid/realms/staff");
    private RSAKey key;
    private StaffProductJwtDecoder decoder;

    @BeforeEach
    void setUp() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("fixture-key").generate();
        NimbusJwtDecoder nimbus = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        decoder = new StaffProductJwtDecoder(nimbus, ISSUER, Clock.systemUTC());
    }

    @Test
    @DisplayName("専用HTTPS staff issuer以外を設定しない")
    void rejectsInvalidIssuerConfiguration() {
        // Given
        List<String> invalid = List.of("http://staff-fixture.invalid/realms/staff",
                "https://staff-fixture.invalid/realms/m2m",
                "https://staff-fixture.invalid/realms/staff?x=y",
                "https://user@staff-fixture.invalid/realms/staff");

        // When
        // Then
        for (String issuer : invalid) {
            Assertions.assertThatThrownBy(() -> StaffProductJwtDecoder.create(URI.create(issuer)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("正しい署名と原価操作候補roleのトークンを検証する")
    void verifiesSignedAccessToken() throws Exception {
        // Given
        String read = token(JWSAlgorithm.RS256, key, Map.of());
        String write = token(JWSAlgorithm.RS256, key, Map.of("aud", List.of("product-api"),
                "resource_access", resources(List.of("product.cost.write"))));

        // When
        // Then
        Jwt readToken = decoder.decode(read);
        Jwt writeToken = decoder.decode(write);
        Assertions.assertThat(readToken.getSubject()).isEqualTo("fixture-subject");
        Assertions.assertThat(writeToken.getAudience()).containsExactly("product-api");
        Assertions.assertThat(StaffProductClaim.COST_READ.matches(readToken, ISSUER)).isTrue();
        Assertions.assertThat(StaffProductClaim.COST_WRITE.matches(readToken, ISSUER)).isFalse();
        Assertions.assertThat(StaffProductClaim.COST_WRITE.matches(writeToken, ISSUER)).isTrue();
        Assertions.assertThat(StaffProductClaim.COST_READ.matches(writeToken, ISSUER)).isFalse();
    }

    @Test
    @DisplayName("署名鍵・アルゴリズムの相違を拒否する")
    void rejectsSignatureAndAlgorithm() throws Exception {
        // Given
        RSAKey other = new RSAKeyGenerator(2048).keyID("fixture-key").generate();
        List<String> invalid = List.of(token(JWSAlgorithm.RS256, other, Map.of()),
                token(JWSAlgorithm.RS512, key, Map.of()), "malformed");

        // When
        // Then
        for (String token : invalid) {
            Assertions.assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class)
                    .hasMessage("Invalid staff access token").hasNoCause();
        }
    }

    @Test
    @DisplayName("署名済みでも他用途・混合aud・不正role型・期限を拒否する")
    void rejectsSignedInvalidClaims() throws Exception {
        // Given
        long now = Instant.now().getEpochSecond();
        List<Map<String, Object>> invalid = List.of(
                Map.of("iss", "https://staff-fixture.invalid/realms/m2m"),
                Map.of("azp", "member-admin"), Map.of("azp", "core-product-cost"),
                Map.of("typ", "ID"), Map.of("sub", 42), Map.of("sub", " "),
                Map.of("aud", List.of("product-api", "product-internal")),
                Map.of("aud", List.of("product-api", "product-api")),
                Map.of("resource_access", Map.of("other-api", Map.of("roles", List.of("product.cost.read")))),
                Map.of("resource_access", resources(List.of("other.role"))),
                Map.of("resource_access", resources(List.of("product.cost.read", 42))),
                Map.of("resource_access", Map.of("product-api", Map.of("roles", "product.cost.read"))),
                Map.of("exp", now - 1), Map.of("iat", now + 60), Map.of("nbf", now + 60),
                Map.of("exp", Long.toString(now + 240)));

        // When
        // Then
        for (Map<String, Object> overrides : invalid) {
            String token = token(JWSAlgorithm.RS256, key, overrides);
            Assertions.assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class)
                    .hasMessage("Invalid staff access token").hasNoCause();
        }
    }

    private Map<String, Object> resources(List<?> roles) {
        return Map.of("product-api", Map.of("roles", roles));
    }

    private String token(JWSAlgorithm algorithm, RSAKey signingKey, Map<String, Object> overrides) throws Exception {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new HashMap<>(Map.of("iss", ISSUER.toASCIIString(),
                "sub", "fixture-subject", "azp", "admin", "aud", "product-api", "typ", "Bearer",
                "resource_access", resources(List.of("product.cost.read")), "iat", now - 1, "exp", now + 240));
        claims.putAll(overrides);
        JWSObject signed = new JWSObject(new JWSHeader.Builder(algorithm).keyID(signingKey.getKeyID()).build(),
                new Payload(JsonMapper.builder().build().writeValueAsString(claims)));
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }
}
