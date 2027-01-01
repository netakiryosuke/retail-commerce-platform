package com.netakiryosuke.mockpsp.configuration;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PspSignedTokenTest {
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("実RSA署名の検証成功と異なる署名鍵の拒否")
    void validatesSignature() throws Exception {
        // Given
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair trusted = generator.generateKeyPair();
        KeyPair untrusted = generator.generateKeyPair();
        PspTokenPolicy policy = new PspTokenPolicy(new PspSecurityProperties(true, ISSUER,
                ISSUER + "/protocol/openid-connect/certs", "fixture-sub", "fixture-merchant"),
                Clock.fixed(NOW, ZoneOffset.UTC));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) trusted.getPublic())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(policy);
        // When
        PspAuthentication authentication = policy.authenticate(decoder.decode(signedToken(trusted)));
        // Then
        assertThat(authentication.getPrincipal()).isEqualTo("fixture-merchant");
        assertThatThrownBy(() -> decoder.decode(signedToken(untrusted))).isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("実際のdecoderは固定JWKSで署名検証し新kidへrotationし無効化後に同じtokenを拒否")
    void rotatesFixedJwks() throws Exception {
        // Given
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair first = generator.generateKeyPair();
        KeyPair next = generator.generateKeyPair();
        KeyPair untrusted = generator.generateKeyPair();
        AtomicReference<String> keySet = new AtomicReference<>(jwks(first, "first"));
        AtomicInteger fetches = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            fetches.incrementAndGet();
            byte[] bytes = keySet.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        try {
            String jwkUri = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
            PspSecurityConfiguration configuration = new PspSecurityConfiguration();
            PspSecurityProperties enabled = new PspSecurityProperties(true, ISSUER, jwkUri,
                    "fixture-sub", "fixture-merchant");
            PspTokenPolicy policy = new PspTokenPolicy(enabled, Clock.fixed(NOW, ZoneOffset.UTC));
            JwtDecoder decoder = configuration.jwtDecoder(enabled, policy);
            String firstToken = signedToken(first, "first", "psp.authorization.read");
            String nextToken = signedToken(next, "next", "psp.authorization.read");
            // When / Then
            assertThat(policy.authenticate(decoder.decode(firstToken)).getPrincipal()).isEqualTo("fixture-merchant");
            assertThatThrownBy(() -> decoder.decode(signedToken(untrusted, "first", "psp.authorization.read")))
                    .isInstanceOf(JwtException.class);
            assertThatThrownBy(() -> decoder.decode(signedToken(first, "first", List.of("psp.authorization.read"))))
                    .isInstanceOf(JwtException.class);
            keySet.set(jwks(next, "next"));
            assertThat(policy.authenticate(decoder.decode(nextToken)).getPrincipal()).isEqualTo("fixture-merchant");
            assertThat(fetches.get()).isGreaterThanOrEqualTo(2);
            PspSecurityProperties disabled = new PspSecurityProperties(false, ISSUER, jwkUri,
                    "fixture-sub", "fixture-merchant");
            JwtDecoder disabledDecoder = configuration.jwtDecoder(disabled,
                    new PspTokenPolicy(disabled, Clock.fixed(NOW, ZoneOffset.UTC)));
            assertThatThrownBy(() -> disabledDecoder.decode(nextToken)).isInstanceOf(JwtException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("JWKSのredirect先へアクセスしない")
    void rejectsJwksRedirect() throws Exception {
        // Given
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair trusted = generator.generateKeyPair();
        AtomicInteger redirected = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().set("Location", "/redirected");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/redirected", exchange -> {
            redirected.incrementAndGet();
            byte[] bytes = jwks(trusted, "first").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        try {
            PspSecurityProperties properties = new PspSecurityProperties(true, ISSUER,
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks",
                    "fixture-sub", "fixture-merchant");
            JwtDecoder decoder = new PspSecurityConfiguration().jwtDecoder(properties,
                    new PspTokenPolicy(properties, Clock.fixed(NOW, ZoneOffset.UTC)));
            // When / Then
            assertThatThrownBy(() -> decoder.decode(signedToken(trusted, "first", "psp.authorization.read")))
                    .isInstanceOf(JwtException.class);
            assertThat(redirected.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    private static String jwks(KeyPair pair, String keyId) {
        return new JWKSet(new RSAKey.Builder((RSAPublicKey) pair.getPublic()).keyID(keyId).build()).toString();
    }

    private static String signedToken(KeyPair keyPair) throws Exception {
        return signedToken(keyPair, "first", "psp.authorization.read");
    }

    private static String signedToken(KeyPair keyPair, String keyId, Object scope) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject("fixture-sub")
                .audience("psp-api").claim("azp", "ec-psp").claim("typ", "Bearer")
                .claim("scope", scope).issueTime(Date.from(NOW.minusSeconds(1)))
                .expirationTime(Date.from(NOW.plusSeconds(299))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID(keyId).build(), claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return jwt.serialize();
    }
}
