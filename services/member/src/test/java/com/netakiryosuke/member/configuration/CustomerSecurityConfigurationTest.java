package com.netakiryosuke.member.configuration;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

class CustomerSecurityConfigurationTest {
    @Test
    @DisplayName("署名済み顧客JWTのissuerを変換前の文字列で照合する")
    void rejectsNormalizedIssuer() throws Exception {
        // Given
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair key = generator.generateKeyPair();
        byte[] jwks = new JWKSet(new RSAKey.Builder((RSAPublicKey) key.getPublic()).keyID("fixture-key").build())
                .toString().getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/customer/protocol/openid-connect/certs", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(jwks);
            }
        });
        server.start();
        // When・Then
        try {
            String issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/customer";
            JwtDecoder decoder = new CustomerSecurityConfiguration().customerJwtDecoder(new CustomerIssuerProperties(issuer));
            Instant now = Clock.systemUTC().instant();
            Assertions.assertThat(decoder.decode(signed(key, issuer, now)).getSubject()).isEqualTo("fixture-subject");
            Assertions.assertThatThrownBy(() -> decoder.decode(signed(key, issuer.replace("http:", "HTTP:"), now)))
                    .isInstanceOf(JwtException.class);
        } finally {
            server.stop(0);
        }
    }

    private static String signed(KeyPair key, String issuer, Instant now) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject("fixture-subject")
                .audience("member-api").claim("azp", "storefront").claim("typ", "Bearer")
                .claim("sid", "fixture-session").claim("scope", "openid email member.read")
                .issueTime(Date.from(now.minusSeconds(10))).expirationTime(Date.from(now.plusSeconds(60))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID("fixture-key").build(), claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) key.getPrivate()));
        return jwt.serialize();
    }
}
