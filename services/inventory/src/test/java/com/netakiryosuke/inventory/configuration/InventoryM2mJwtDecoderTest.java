package com.netakiryosuke.inventory.configuration;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

class InventoryM2mJwtDecoderTest {
    private static final String CERTS = "/realms/m2m/protocol/openid-connect/certs";
    private static final String SUBJECT = "fixture-service-account";
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private RSAKey signingKey;
    private HttpServer server;
    private String issuer;

    @BeforeEach
    void startServer() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("fixture-key-one").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/m2m";
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("固定JWKSのRS256署名を受理し別署名鍵や別の署名方式を拒否する")
    void acceptsOnlyTrustedSignatureAndAlgorithm() throws Exception {
        // Given
        serveJwks(new AtomicReference<>(signingKey));
        InventoryM2mJwtDecoder decoder = decoder(SUBJECT);
        String valid = token(JWSAlgorithm.RS256, signingKey, NOW, NOW.plusSeconds(300));
        RSAKey otherKey = new RSAKeyGenerator(2048).keyID(signingKey.getKeyID()).generate();
        String otherSignature = token(JWSAlgorithm.RS256, otherKey, NOW, NOW.plusSeconds(300));
        String otherAlgorithm = token(JWSAlgorithm.RS512, signingKey, NOW, NOW.plusSeconds(300));
        // When
        Jwt verified = decoder.decode(valid);
        // Then
        Assertions.assertThat(verified.getSubject()).isEqualTo(SUBJECT);
        Assertions.assertThat(verified.getAudience()).containsExactly("inventory-api");
        for (String rejected : List.of(otherSignature, otherAlgorithm)) {
            Assertions.assertThatThrownBy(() -> decoder.decode(rejected)).isInstanceOf(BadJwtException.class)
                    .hasMessage("Invalid inventory M2M access token").hasNoCause();
        }
    }

    @Test
    @DisplayName("実署名が正しくても期限切れと最大寿命を超えるtokenを拒否する")
    void rejectsExpiredAndOverlongSignedTokens() throws Exception {
        // Given
        serveJwks(new AtomicReference<>(signingKey));
        InventoryM2mJwtDecoder decoder = decoder(SUBJECT);
        String expired = token(JWSAlgorithm.RS256, signingKey, NOW.minusSeconds(60), NOW);
        String overlong = token(JWSAlgorithm.RS256, signingKey, NOW, NOW.plusSeconds(301));
        // When・Then
        Assertions.assertThatThrownBy(() -> decoder.decode(expired)).isInstanceOf(BadJwtException.class);
        Assertions.assertThatThrownBy(() -> decoder.decode(overlong)).isInstanceOf(BadJwtException.class);
    }

    @Test
    @DisplayName("実署名に成功する異常な生claim型・欠落・別用途をdecoderが拒否する")
    void rejectsMalformedSignedWireClaims() throws Exception {
        // Given
        serveJwks(new AtomicReference<>(signingKey));
        InventoryM2mJwtDecoder decoder = decoder(SUBJECT);
        Map<String, Object> validClaims = Map.of(
                "iss", issuer, "sub", SUBJECT, "aud", "inventory-api",
                "iat", NOW.getEpochSecond(), "exp", NOW.plusSeconds(300).getEpochSecond(),
                "azp", "ec-inventory", "typ", "Bearer", "scope", "ec.inventory.read");
        List<Map<String, Object>> malformedClaims = List.of(
                Map.of("iss", List.of(issuer)),
                Map.of("iss", issuer.replace("/m2m", "/staff")),
                Map.of("sub", 42),
                Map.of("azp", List.of("ec-inventory")),
                Map.of("typ", "ID"),
                Map.of("scope", List.of("ec.inventory.read")),
                Map.of("scope", "ec.inventory.read ec.inventory.write"),
                Map.of("aud", List.of("inventory-api", "other-api")),
                Map.of("aud", List.of("inventory-api", "inventory-api")),
                Map.of("iat", Long.toString(NOW.getEpochSecond())),
                Map.of("iat", NOW.getEpochSecond() + 0.5),
                Map.of("exp", Long.MAX_VALUE),
                Collections.singletonMap("nbf", null),
                Map.of("nbf", NOW.plusSeconds(1).getEpochSecond()));
        // When・Then
        Assertions.assertThat(decoder.decode(rawToken(validClaims)).getSubject()).isEqualTo(SUBJECT);
        for (Map<String, Object> malformed : malformedClaims) {
            Map<String, Object> claims = new HashMap<>(validClaims);
            claims.putAll(malformed);
            String token = rawToken(claims);
            Assertions.assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class)
                    .hasMessage("Invalid inventory M2M access token").hasNoCause();
        }
        for (String required : validClaims.keySet()) {
            Map<String, Object> claims = new HashMap<>(validClaims);
            claims.remove(required);
            String token = rawToken(claims);
            Assertions.assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);
        }
    }

    @Test
    @DisplayName("固定JWKSの鍵更新に追従し許可主体の削除後は既発行tokenも拒否する")
    void refreshesRotatedKeyAndRejectsRevokedSubject() throws Exception {
        // Given
        AtomicReference<RSAKey> publishedKey = new AtomicReference<>(signingKey);
        serveJwks(publishedKey);
        InventoryM2mJwtDecoder allowed = decoder(SUBJECT);
        String original = token(JWSAlgorithm.RS256, signingKey, NOW, NOW.plusSeconds(60));
        RSAKey rotatedKey = new RSAKeyGenerator(2048).keyID("fixture-key-two").generate();
        String rotated = token(JWSAlgorithm.RS256, rotatedKey, NOW, NOW.plusSeconds(60));
        // When
        Jwt first = allowed.decode(original);
        publishedKey.set(rotatedKey);
        Jwt second = allowed.decode(rotated);
        // Then
        Assertions.assertThat(first.getSubject()).isEqualTo(SUBJECT);
        Assertions.assertThat(second.getSubject()).isEqualTo(SUBJECT);
        Assertions.assertThatThrownBy(() -> decoder(null).decode(rotated)).isInstanceOf(BadJwtException.class);
    }

    @Test
    @DisplayName("固定JWKSからのリダイレクトを追跡しない")
    void refusesRedirectedJwks() throws Exception {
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
        InventoryM2mJwtDecoder decoder = decoder(SUBJECT);
        String valid = token(JWSAlgorithm.RS256, signingKey, NOW, NOW.plusSeconds(60));
        // When・Then
        Assertions.assertThatThrownBy(() -> decoder.decode(valid)).isInstanceOf(BadJwtException.class);
        Assertions.assertThat(redirected.get()).isZero();
    }

    @Test
    @Timeout(value = 8, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("固定JWKS応答の無期限待機を拒否する")
    void refusesStalledJwks() throws Exception {
        // Given
        AtomicInteger requests = new AtomicInteger();
        server.createContext(CERTS, exchange -> {
            requests.incrementAndGet();
            try {
                Thread.sleep(6000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        InventoryM2mJwtDecoder decoder = decoder(SUBJECT);
        String valid = token(JWSAlgorithm.RS256, signingKey, NOW, NOW.plusSeconds(60));
        // When・Then
        Assertions.assertThatThrownBy(() -> decoder.decode(valid)).isInstanceOf(BadJwtException.class);
        Assertions.assertThat(requests.get()).isPositive();
    }

    @Test
    @Timeout(value = 8, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("固定JWKS応答のヘッダー受信後も本文待機に上限を設ける")
    void refusesStalledJwksBody() throws Exception {
        // Given
        AtomicInteger requests = new AtomicInteger();
        server.createContext(CERTS, exchange -> {
            requests.incrementAndGet();
            byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream body = exchange.getResponseBody()) {
                body.write(jwks, 0, 1);
                body.flush();
                Thread.sleep(6000);
                body.write(jwks, 1, jwks.length - 1);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        InventoryM2mJwtDecoder decoder = decoder(SUBJECT);
        String valid = token(JWSAlgorithm.RS256, signingKey, NOW, NOW.plusSeconds(60));
        // When・Then
        Assertions.assertThatThrownBy(() -> decoder.decode(valid)).isInstanceOf(BadJwtException.class);
        Assertions.assertThat(requests.get()).isPositive();
    }

    private void serveJwks(AtomicReference<RSAKey> publishedKey) {
        server.createContext(CERTS, exchange -> {
            byte[] jwks = new JWKSet(publishedKey.get().toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream body = exchange.getResponseBody()) {
                body.write(jwks);
            }
        });
    }

    private InventoryM2mJwtDecoder decoder(String subject) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("inventory.security.ec-m2m.enabled", "true")
                .withProperty("inventory.security.ec-m2m.issuer", issuer);
        if (subject != null) {
            environment.withProperty("inventory.security.ec-m2m.subjects[0]", subject);
        }
        return new InventoryM2mJwtDecoder(new InventoryM2mTokenPolicy(environment, Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    private String rawToken(Map<String, Object> claims) throws Exception {
        JWSObject signed = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(signingKey.getKeyID()).build(), new Payload(claims));
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }

    private String token(JWSAlgorithm algorithm, RSAKey key, Instant issuedAt, Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject(SUBJECT)
                .audience("inventory-api").issueTime(Date.from(issuedAt)).expirationTime(Date.from(expiresAt))
                .claim("azp", "ec-inventory").claim("typ", "Bearer").claim("scope", "ec.inventory.read").build();
        SignedJWT signed = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(key.getKeyID()).build(), claims);
        signed.sign(new RSASSASigner(key));
        return signed.serialize();
    }
}
