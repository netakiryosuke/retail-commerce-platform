package com.netakiryosuke.productmaster.security;

import com.nimbusds.jwt.SignedJWT;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

public final class StaffProductJwtDecoder implements JwtDecoder {
    private final NimbusJwtDecoder delegate;
    private final URI issuer;
    private final Clock clock;

    public static StaffProductJwtDecoder create(URI trustedIssuer) {
        validateIssuer(trustedIssuer);
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(3));
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri(trustedIssuer.toASCIIString() + "/protocol/openid-connect/certs")
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(factory))
                .build();
        return new StaffProductJwtDecoder(decoder, trustedIssuer, Clock.systemUTC());
    }

    StaffProductJwtDecoder(NimbusJwtDecoder delegate, URI issuer, Clock clock) {
        validateIssuer(issuer);
        this.delegate = Objects.requireNonNull(delegate);
        this.issuer = issuer;
        this.clock = Objects.requireNonNull(clock);
    }

    private static void validateIssuer(URI issuer) {
        if (issuer == null || !Objects.equals(issuer.getScheme(), "https") || issuer.getHost() == null
                || issuer.getUserInfo() != null || issuer.getQuery() != null || issuer.getFragment() != null
                || !Objects.equals(issuer.getRawPath(), "/realms/staff")) {
            throw new IllegalArgumentException("スタッフissuerの設定が不正です");
        }
    }

    @Override
    public Jwt decode(String token) {
        try {
            Jwt verified = delegate.decode(token);
            Map<String, Object> raw = SignedJWT.parse(token).getPayload().toJSONObject();
            if (raw == null || !Objects.equals(verified.getHeaders().get("alg"), "RS256")
                    || !validDates(raw) || !validStaffClaims(raw)) {
                throw new BadJwtException("Invalid staff access token");
            }
            return verified;
        } catch (RuntimeException | ParseException exception) {
            throw new BadJwtException("Invalid staff access token");
        }
    }

    private boolean validStaffClaims(Map<String, Object> raw) {
        Map<String, Object> claims = new HashMap<>(raw);
        if (claims.get("aud") instanceof String audience) {
            claims.put("aud", List.of(audience));
        }
        return StaffProductClaim.COST_READ.matchesClaims(claims, issuer)
                || StaffProductClaim.COST_WRITE.matchesClaims(claims, issuer)
                || StaffProductClaim.BRAND_READ.matchesClaims(claims, issuer)
                || StaffProductClaim.PRODUCT_READ.matchesClaims(claims, issuer)
                || StaffProductClaim.CATEGORY_READ.matchesClaims(claims, issuer)
                || StaffProductClaim.TAX_CLASSIFICATION_READ.matchesClaims(claims, issuer)
                || StaffProductClaim.TAX_RATE_READ.matchesClaims(claims, issuer);
    }

    private boolean validDates(Map<String, Object> claims) {
        Instant issuedAt = numericDate(claims.get("iat"));
        Instant expiresAt = numericDate(claims.get("exp"));
        Instant now = clock.instant();
        return issuedAt.isAfter(Instant.EPOCH) && !issuedAt.isAfter(now)
                && expiresAt.isAfter(issuedAt) && expiresAt.isAfter(now)
                && (!claims.containsKey("nbf") || !numericDate(claims.get("nbf")).isAfter(now));
    }

    private Instant numericDate(Object claim) {
        if (!(claim instanceof Number number)) {
            throw new IllegalArgumentException("Invalid token date");
        }
        long seconds = new BigDecimal(number.toString()).longValueExact();
        Math.multiplyExact(seconds, 1000);
        return Instant.ofEpochSecond(seconds);
    }
}
