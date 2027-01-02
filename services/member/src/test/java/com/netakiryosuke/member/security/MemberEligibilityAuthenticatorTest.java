package com.netakiryosuke.member.security;

import com.netakiryosuke.member.configuration.MemberEligibilitySecurityProperties;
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
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtException;

class MemberEligibilityAuthenticatorTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String EC_SCOPE = "ec.member.eligibility";
    private static final String POINT_SCOPE = "point.member.eligibility";

    @Test
    @DisplayName("固定JWKSの実署名と用途別認証を検証し、鍵更新と主体対応表による失効を確認する")
    void authenticatesSignedPurposeSpecificTokens() throws Exception {
        // Given
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair trusted = generator.generateKeyPair();
        KeyPair next = generator.generateKeyPair();
        KeyPair untrusted = generator.generateKeyPair();
        AtomicReference<String> keys = new AtomicReference<>(jwks(trusted, "first"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/m2m/protocol/openid-connect/certs", exchange -> {
            byte[] bytes = keys.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        // When・Then
        try {
            String issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/m2m";
            MemberEligibilitySecurityProperties properties = properties(issuer);
            MemberEligibilityAuthenticator authenticator = properties.authenticator(CLOCK);
            String ec = signed(trusted, "first", issuer, Map.of());
            String point = signed(trusted, "first", issuer, Map.of("azp", "fixture-point",
                    "sub", "fixture-point-sub", "scope", POINT_SCOPE));
            VerifiedMemberMachineAuthentication ecAuth = authenticator.authenticate(ec);
            VerifiedMemberMachineAuthentication pointAuth = authenticator.authenticate(point);
            keys.set(jwks(next, "next"));
            VerifiedMemberMachineAuthentication rotated = authenticator.authenticate(signed(next, "next", issuer, Map.of()));
            Assertions.assertThat(ecAuth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                    .containsExactly("SCOPE_" + EC_SCOPE);
            Assertions.assertThat(pointAuth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                    .containsExactly("SCOPE_" + POINT_SCOPE);
            Assertions.assertThat(rotated.isAuthenticated()).isTrue();
            Assertions.assertThatThrownBy(() -> authenticator.authenticate(signed(untrusted, "next", issuer, Map.of())))
                    .isInstanceOf(JwtException.class);
            for (Map<String, Object> changes : List.<Map<String, Object>>of(
                    Map.of("iss", issuer.replace("/m2m", "/customer")),
                    Map.of("iss", issuer.replace("http:", "HTTP:")),
                    Map.of("iss", " " + issuer),
                    Map.of("iss", issuer + " "),
                    Map.of("aud", List.of("member-internal", "extra")),
                    Map.of("aud", "member-api"),
                    Map.of("typ", "ID"),
                    Map.of("azp", "fixture-point"),
                    Map.of("sub", "fixture-point-sub"),
                    Map.of("sub", 123),
                    Map.of("scope", POINT_SCOPE),
                    Map.of("scope", EC_SCOPE + " " + POINT_SCOPE),
                    Map.of("scope", EC_SCOPE + ".extra"),
                    Map.of("scope", List.of(EC_SCOPE)),
                    Map.of("scope", "ec.member.*"),
                    Map.of("iat", Date.from(NOW.plusSeconds(1))),
                    Map.of("nbf", Date.from(NOW.plusSeconds(1))),
                    Map.of("nbf", "123"),
                    Map.of("exp", Date.from(NOW)),
                    Map.of("exp", Date.from(NOW.plusSeconds(300))))) {
                Assertions.assertThatThrownBy(() -> authenticator.authenticate(signed(next, "next", issuer, changes)))
                        .isInstanceOf(JwtException.class);
            }
            MemberEligibilityAuthenticator disabled = new MemberEligibilitySecurityProperties(false, null, null, null, null, null).authenticator(CLOCK);
            Assertions.assertThatThrownBy(() -> disabled.authenticate(ec)).isInstanceOf(JwtException.class);
            MemberEligibilityAuthenticator revoked = new MemberEligibilitySecurityProperties(true, issuer, "fixture-ec", "replacement-sub",
                    "fixture-point", "fixture-point-sub").authenticator(CLOCK);
            Assertions.assertThatThrownBy(() -> revoked.authenticate(signed(next, "next", issuer, Map.of())))
                    .isInstanceOf(JwtException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("未設定または用途間の主体共有を許可して認証を有効化しない")
    void rejectsInvalidConfig() {
        // Given
        String issuer = "https://example.invalid/realms/m2m";
        // When
        Throwable missing = Assertions.catchThrowable(() -> new MemberEligibilitySecurityProperties(true,
                issuer, "fixture-ec", null, "fixture-point", "fixture-point-sub").authenticator(CLOCK));
        Throwable duplicate = Assertions.catchThrowable(() -> new MemberEligibilitySecurityProperties(true,
                issuer, "fixture-ec", "same", "fixture-point", "same").authenticator(CLOCK));
        Throwable otherRealm = Assertions.catchThrowable(() -> properties(issuer.replace("/m2m", "/customer")).authenticator(CLOCK));
        // Then
        Assertions.assertThat(missing).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(duplicate).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(otherRealm).isInstanceOf(IllegalArgumentException.class);
    }

    private static MemberEligibilitySecurityProperties properties(String issuer) {
        return new MemberEligibilitySecurityProperties(true, issuer, "fixture-ec", "fixture-ec-sub",
                "fixture-point", "fixture-point-sub");
    }

    private static String jwks(KeyPair pair, String keyId) {
        return new JWKSet(new RSAKey.Builder((RSAPublicKey) pair.getPublic()).keyID(keyId).build()).toString();
    }

    private static String signed(KeyPair key, String keyId, String issuer, Map<String, Object> changes) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(issuer).subject("fixture-ec-sub")
                .audience("member-internal").claim("azp", "fixture-ec").claim("typ", "Bearer")
                .claim("scope", EC_SCOPE).issueTime(Date.from(NOW.minusSeconds(1)))
                .expirationTime(Date.from(NOW.plusSeconds(299)));
        changes.forEach(claims::claim);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID(keyId).build(), claims.build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) key.getPrivate()));
        return jwt.serialize();
    }
}
