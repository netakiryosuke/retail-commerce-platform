package com.netakiryosuke.productmaster.configuration;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

import org.assertj.core.api.Assertions;

class CoreCostDecoderConfigurationTest {
    private static final String CERTS = "/realms/m2m/protocol/openid-connect/certs";
    private static final String SUBJECT = "fixture-service-account";
    private RSAKey signingKey;
    private HttpServer server;
    private String issuer;

    @BeforeEach
    void startServer() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("fixture-key").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/m2m";
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    @DisplayName("固定JWKSのRS256署名と完全一致するclaimだけを受理する")
    void acceptsOnlyTrustedSignatureAndAlgorithm() throws Exception {
        // Given
        serveJwks();
        CoreCostJwtDecoder decoder = decoder(SUBJECT);
        String valid = token(JWSAlgorithm.RS256, signingKey, Map.of());
        RSAKey untrustedKey = new RSAKeyGenerator(2048).keyID("fixture-key").generate();
        String invalidSignature = token(JWSAlgorithm.RS256, untrustedKey, Map.of());
        String invalidAlgorithm = token(JWSAlgorithm.RS512, signingKey, Map.of());
        JWSObject hmac = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("fixture-key").build(),
                new Payload(JsonMapper.builder().build().writeValueAsString(claims(Map.of()))));
        hmac.sign(new MACSigner(new byte[32]));

        // When
        Jwt jwt = decoder.decode(valid);

        // Then
        Assertions.assertThat(jwt.getSubject()).isEqualTo(SUBJECT);
        Assertions.assertThat(jwt.getAudience()).containsExactly("product-internal");
        for (String rejected : List.of(invalidSignature, invalidAlgorithm, hmac.serialize(), "malformed-fixture")) {
            Assertions.assertThatThrownBy(() -> decoder.decode(rejected)).isInstanceOf(BadJwtException.class)
                    .hasMessage("Invalid M2M access token").hasNoCause();
        }
    }

    @Test
    @DisplayName("署名が正しくても異なるissuer、主体、用途、型、期限を拒否する")
    void rejectsInvalidSignedClaims() throws Exception {
        // Given
        serveJwks();
        CoreCostJwtDecoder decoder = decoder(SUBJECT);
        long now = Instant.now().getEpochSecond();
        List<Map<String, Object>> invalidClaims = List.of(
                Map.of("iss", issuer.replace("/m2m", "/staff")),
                Map.of("azp", "ec-psp"),
                Map.of("sub", "unregistered"),
                Map.of("sub", 42),
                Map.of("aud", List.of("product-internal", "product-api")),
                Map.of("aud", List.of("product-internal", "product-internal")),
                Map.of("scope", "core.cost.read product.cost.read"),
                Map.of("scope", List.of("core.cost.read")),
                Map.of("typ", "ID"),
                Map.of("typ", true),
                Map.of("iat", now + 60),
                Map.of("exp", now - 1),
                Map.of("exp", now + 301),
                Map.of("nbf", now + 60),
                Map.of("iat", String.valueOf(now - 1)),
                Map.of("exp", String.valueOf(now + 240)),
                Map.of("nbf", String.valueOf(now - 1)),
                Map.of("iat", now - 1 + (1L << 61), "exp", now + 240 + (1L << 61)));
        List<Map<String, Object>> malformedDates = new ArrayList<>(invalidClaims);
        for (String name : List.of("iat", "exp", "nbf")) {
            Map<String, Object> nullDate = new HashMap<>();
            nullDate.put(name, null);
            malformedDates.add(nullDate);
        }
        List<String> invalidTokens = new ArrayList<>();
        for (Map<String, Object> invalid : malformedDates) {
            invalidTokens.add(token(JWSAlgorithm.RS256, signingKey, invalid));
        }

        // When
        // Then
        for (String invalid : invalidTokens) {
            Assertions.assertThatThrownBy(() -> decoder.decode(invalid)).isInstanceOf(BadJwtException.class)
                    .hasMessage("Invalid M2M access token").hasNoCause();
        }
    }

    @Test
    @DisplayName("数値subjectを同じ文字列の許可主体に変換して認証しない")
    void rejectsNumericSubjectEvenIfStringRepresentationIsAllowed() throws Exception {
        // Given
        serveJwks();
        CoreCostJwtDecoder decoder = decoder("42");
        String stringSubject = token(JWSAlgorithm.RS256, signingKey, Map.of("sub", "42"));
        String numericSubject = token(JWSAlgorithm.RS256, signingKey, Map.of("sub", 42));

        // When
        Jwt jwt = decoder.decode(stringSubject);

        // Then
        Assertions.assertThat(jwt.getSubject()).isEqualTo("42");
        Assertions.assertThatThrownBy(() -> decoder.decode(numericSubject)).isInstanceOf(BadJwtException.class);
    }

    @Test
    @DisplayName("緊急許可取消後は既発行の正当な署名tokenも拒否する")
    void rejectsRevokedSubject() throws Exception {
        // Given
        serveJwks();
        String valid = token(JWSAlgorithm.RS256, signingKey, Map.of());
        CoreCostJwtDecoder allowed = decoder(SUBJECT);
        CoreCostJwtDecoder revoked = decoder("another-subject");

        // When
        Jwt jwt = allowed.decode(valid);

        // Then
        Assertions.assertThat(jwt.getSubject()).isEqualTo(SUBJECT);
        Assertions.assertThatThrownBy(() -> revoked.decode(valid)).isInstanceOf(BadJwtException.class);
    }

    @Test
    @DisplayName("JWKSのリダイレクトを追跡せず認証を拒否する")
    void doesNotFollowJwksRedirect() throws Exception {
        // Given
        AtomicInteger redirected = new AtomicInteger();
        server.createContext(CERTS, exchange -> {
            exchange.getResponseHeaders().set("Location", "/redirected");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/redirected", exchange -> {
            redirected.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        CoreCostJwtDecoder decoder = decoder(SUBJECT);
        String valid = token(JWSAlgorithm.RS256, signingKey, Map.of());

        // When
        // Then
        Assertions.assertThatThrownBy(() -> decoder.decode(valid)).isInstanceOf(BadJwtException.class);
        Assertions.assertThat(redirected.get()).isZero();
    }

    @Test
    @Timeout(value = 8, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("JWKS応答の無期限待機を許さない")
    void rejectsStalledJwksResponseWithinBound() throws Exception {
        // Given
        AtomicInteger requested = new AtomicInteger();
        server.createContext(CERTS, exchange -> {
            requested.incrementAndGet();
            try {
                Thread.sleep(10000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        CoreCostJwtDecoder decoder = decoder(SUBJECT);
        String valid = token(JWSAlgorithm.RS256, signingKey, Map.of());

        // When
        // Then
        Assertions.assertThatThrownBy(() -> decoder.decode(valid)).isInstanceOf(BadJwtException.class);
        Assertions.assertThat(requested.get()).isPositive();
    }

    private void serveJwks() {
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        server.createContext(CERTS, exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream responseBody = exchange.getResponseBody()) {
                responseBody.write(jwks);
            }
        });
    }

    private CoreCostJwtDecoder decoder(String subject) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("product.security.core-cost.issuer", issuer)
                .withProperty("product.security.core-cost.subjects[0]", subject);
        return new CoreCostDecoderConfiguration().coreCostJwtDecoder(environment);
    }

    private String token(JWSAlgorithm algorithm, RSAKey key, Map<String, Object> overrides) throws Exception {
        JWSObject signed = new JWSObject(new JWSHeader.Builder(algorithm).keyID(key.getKeyID()).build(),
                new Payload(JsonMapper.builder().build().writeValueAsString(claims(overrides))));
        signed.sign(new RSASSASigner(key));
        return signed.serialize();
    }

    private Map<String, Object> claims(Map<String, Object> overrides) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new HashMap<>(Map.of(
                "iss", issuer, "sub", SUBJECT, "azp", "core-product-cost",
                "aud", "product-internal", "scope", "core.cost.read", "typ", "Bearer",
                "iat", now - 1, "exp", now + 240));
        claims.putAll(overrides);
        return claims;
    }
}
