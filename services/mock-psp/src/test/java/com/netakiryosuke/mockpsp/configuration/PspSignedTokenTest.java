package com.netakiryosuke.mockpsp.configuration;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtException;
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

    private static String signedToken(KeyPair keyPair) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject("fixture-sub")
                .audience("psp-api").claim("azp", "ec-psp").claim("typ", "Bearer")
                .claim("scope", "psp.authorization.read").issueTime(Date.from(NOW.minusSeconds(1)))
                .expirationTime(Date.from(NOW.plusSeconds(299))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return jwt.serialize();
    }
}
