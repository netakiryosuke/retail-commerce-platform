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
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import tools.jackson.databind.json.JsonMapper;

class StaffProductCurrentnessTest {
    private static final URI ISSUER = URI.create("https://staff-fixture.invalid/realms/staff");
    private RSAKey key;
    private StaffProductCurrentness currentness;

    @BeforeEach
    void setUp() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("fixture-key").generate();
        NimbusJwtDecoder nimbus = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        currentness = new StaffProductCurrentness(new StaffProductJwtDecoder(nimbus, ISSUER, Clock.systemUTC()), ISSUER);
    }

    @Test
    @DisplayName("署名済みOTPセッションと同一tokenへの現在権限照会が一致する")
    void matchesValidSessionWithoutFreshMfaRequirement() throws Exception {
        // Given
        String token = token(key, Map.of("auth_time", Instant.now().minusSeconds(86400).getEpochSecond()));
        AtomicInteger calls = new AtomicInteger();

        // When
        boolean matched = currentness.matches(token, StaffProductClaim.COST_READ, submitted -> {
            Assertions.assertThat(submitted).isEqualTo(token);
            calls.incrementAndGet();
            return response(Map.of());
        });

        // Then
        Assertions.assertThat(matched).isTrue();
        Assertions.assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("roleを剥奪した場合とlogoutした場合に同一tokenの肯定結果を再利用しない")
    void checksCurrentnessEveryTime() throws Exception {
        // Given
        String token = token(key, Map.of());
        AtomicInteger calls = new AtomicInteger();

        // When
        boolean initial = currentness.matches(token, StaffProductClaim.COST_READ, submitted -> {
            calls.incrementAndGet();
            return response(Map.of());
        });
        boolean revoked = currentness.matches(token, StaffProductClaim.COST_READ, submitted -> {
            calls.incrementAndGet();
            return response(Map.of("resource_access", resources(List.of("product.cost.write"))));
        });
        boolean loggedOut = currentness.matches(token, StaffProductClaim.COST_READ, submitted -> {
            calls.incrementAndGet();
            return Map.of("active", false);
        });

        // Then
        Assertions.assertThat(initial).isTrue();
        Assertions.assertThat(revoked).isFalse();
        Assertions.assertThat(loggedOut).isFalse();
        Assertions.assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("署名・MFA証拠・対象操作roleが不正なtokenを照会前に拒否する")
    void rejectsInvalidSignedMfaBeforeIntrospection() throws Exception {
        // Given
        long now = Instant.now().getEpochSecond();
        RSAKey other = new RSAKeyGenerator(2048).keyID("fixture-key").generate();
        List<Map<String, Object>> invalid = List.of(Map.of("acr", "1"), Map.of("acr", 2),
                Map.of("amr", List.of("pwd")), Map.of("amr", List.of("otp")), Map.of("amr", "pwd otp"),
                Map.of("amr", List.of("pwd", "otp", 1)), Map.of("auth_time", 0),
                Map.of("auth_time", now + 10), Map.of("auth_time", Long.toString(now - 60)),
                Map.of("auth_time", 1.5), Map.of("resource_access", resources(List.of("product.cost.write"))),
                Map.of("azp", "core-product-cost"), Map.of("exp", now - 1));
        AtomicInteger calls = new AtomicInteger();

        // When
        // Then
        for (Map<String, Object> overrides : invalid) {
            Assertions.assertThat(currentness.matches(token(key, overrides), StaffProductClaim.COST_READ, submitted -> {
                calls.incrementAndGet();
                return response(Map.of());
            })).isFalse();
        }
        for (String missing : List.of("acr", "amr", "auth_time")) {
            Assertions.assertThat(currentness.matches(token(key, Map.of(), missing), StaffProductClaim.COST_READ, submitted -> {
                calls.incrementAndGet();
                return response(Map.of());
            })).isFalse();
        }
        Assertions.assertThat(currentness.matches(token(other, Map.of()), StaffProductClaim.COST_READ, submitted -> {
            calls.incrementAndGet();
            return response(Map.of());
        })).isFalse();
        Assertions.assertThat(calls.get()).isZero();
    }

    @Test
    @DisplayName("active・sub・azp・単一audience・現在roleの欠落と異常型を拒否する")
    void rejectsInvalidIntrospectionClaims() throws Exception {
        // Given
        String token = token(key, Map.of());
        List<Map<String, Object>> invalid = List.of(Map.of("active", "true"), Map.of("active", false),
                Map.of("sub", "another-subject"), Map.of("sub", 1), Map.of("azp", "member-admin"),
                Map.of("aud", List.of("product-api", "product-internal")), Map.of("aud", List.of("product-api", "product-api")),
                Map.of("aud", "product-internal"), Map.of("resource_access", Map.of("other-api", Map.of("roles", List.of("product.cost.read")))),
                Map.of("resource_access", resources(List.of("product.cost.read", 1))),
                Map.of("resource_access", Map.of("product-api", Map.of("roles", "product.cost.read"))));

        // When
        // Then
        for (Map<String, Object> overrides : invalid) {
            Assertions.assertThat(currentness.matches(token, StaffProductClaim.COST_READ, submitted -> response(overrides))).isFalse();
        }
        for (String missing : List.of("active", "sub", "azp", "aud", "resource_access")) {
            Map<String, Object> claims = response(Map.of());
            claims.remove(missing);
            Assertions.assertThat(currentness.matches(token, StaffProductClaim.COST_READ, submitted -> claims)).isFalse();
        }
        Assertions.assertThat(currentness.matches(token, StaffProductClaim.COST_READ, submitted -> response(Map.of("aud", "product-api")))).isTrue();
    }

    @Test
    @DisplayName("現在権限があっても署名済tokenに対象roleがなければ許可しない")
    void matchesOnlyRequestedRole() throws Exception {
        // Given
        String read = token(key, Map.of());
        String write = token(key, Map.of("resource_access", resources(List.of("product.cost.write"))));
        Map<String, Object> currentWrite = response(Map.of("resource_access", resources(List.of("product.cost.write"))));

        // When
        // Then
        Assertions.assertThat(currentness.matches(read, StaffProductClaim.COST_WRITE, submitted -> currentWrite)).isFalse();
        Assertions.assertThat(currentness.matches(write, StaffProductClaim.COST_WRITE, submitted -> currentWrite)).isTrue();
        Assertions.assertThat(currentness.matches(write, StaffProductClaim.COST_WRITE, submitted -> response(Map.of()))).isFalse();
    }

    @Test
    @DisplayName("照会失敗・応答不明を認可しない")
    void rejectsUnavailableIntrospection() throws Exception {
        // Given
        String token = token(key, Map.of());

        // When
        // Then
        Assertions.assertThat(currentness.matches(token, StaffProductClaim.COST_READ, submitted -> {
            throw new IllegalStateException("synthetic unavailable");
        })).isFalse();
        Assertions.assertThat(currentness.matches(token, StaffProductClaim.COST_READ, submitted -> null)).isFalse();
    }

    @Test
    @DisplayName("商品変更操作は署名済みroleと現行roleが一致しMFA済みの場合だけ認可する")
    void matchesEachWritePermission() throws Exception {
        // Given
        Map<StaffProductClaim, String> writes = Map.of(
                StaffProductClaim.BRAND_WRITE, "product.brand.write",
                StaffProductClaim.PRODUCT_WRITE, "product.write",
                StaffProductClaim.CATEGORY_WRITE, "product.category.write",
                StaffProductClaim.TAX_RATE_WRITE, "tax.rate.write",
                StaffProductClaim.COST_WRITE, "product.cost.write");

        // When
        // Then
        for (Map.Entry<StaffProductClaim, String> operation : writes.entrySet()) {
            StaffProductClaim role = operation.getKey();
            String permission = operation.getValue();
            Map<String, Object> roles = resources(List.of(permission));
            String signed = token(key, Map.of("resource_access", roles));
            Map<String, Object> current = response(Map.of("resource_access", roles));
            AtomicInteger calls = new AtomicInteger();
            Assertions.assertThat(currentness.matches(signed, role, submitted -> {
                Assertions.assertThat(submitted).isEqualTo(signed);
                calls.incrementAndGet();
                return current;
            })).isTrue();
            for (StaffProductClaim other : StaffProductClaim.values()) {
                if (other != role) {
                    Assertions.assertThat(currentness.matches(signed, other, submitted -> current)).isFalse();
                }
            }
            Assertions.assertThat(currentness.matches(signed, role, submitted -> {
                calls.incrementAndGet();
                return response(Map.of("scope", permission));
            })).isFalse();
            Assertions.assertThat(calls.get()).isEqualTo(2);
            String scopeOnly = token(key, Map.of("scope", permission));
            Assertions.assertThat(currentness.matches(scopeOnly, role, submitted -> current)).isFalse();
            String withoutMfa = token(key, Map.of("resource_access", roles, "amr", List.of("pwd")));
            Assertions.assertThat(currentness.matches(withoutMfa, role, submitted -> current)).isFalse();
        }
    }

    private Map<String, Object> resources(List<?> roles) {
        return Map.of("product-api", Map.of("roles", roles));
    }

    private Map<String, Object> response(Map<String, Object> overrides) {
        Map<String, Object> claims = new HashMap<>(Map.of("active", true, "sub", "fixture-subject",
                "azp", "admin", "aud", List.of("product-api"),
                "resource_access", resources(List.of("product.cost.read"))));
        claims.putAll(overrides);
        return claims;
    }

    private String token(RSAKey signingKey, Map<String, Object> overrides, String... missing) throws Exception {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new HashMap<>(Map.ofEntries(Map.entry("iss", ISSUER.toASCIIString()),
                Map.entry("sub", "fixture-subject"), Map.entry("azp", "admin"), Map.entry("aud", "product-api"),
                Map.entry("typ", "Bearer"), Map.entry("resource_access", resources(List.of("product.cost.read"))),
                Map.entry("iat", now - 1), Map.entry("exp", now + 240), Map.entry("auth_time", now - 60),
                Map.entry("acr", "2"), Map.entry("amr", List.of("pwd", "otp"))));
        claims.putAll(overrides);
        for (String name : missing) {
            claims.remove(name);
        }
        JWSObject signed = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
                new Payload(JsonMapper.builder().build().writeValueAsString(claims)));
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }
}
