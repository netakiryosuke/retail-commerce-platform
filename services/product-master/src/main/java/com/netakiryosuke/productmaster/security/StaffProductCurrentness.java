package com.netakiryosuke.productmaster.security;

import com.nimbusds.jwt.SignedJWT;
import java.math.BigDecimal;
import java.net.URI;
import java.text.ParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.security.oauth2.jwt.Jwt;

public final class StaffProductCurrentness {
    private final StaffProductJwtDecoder decoder;
    private final URI trustedIssuer;

    public StaffProductCurrentness(StaffProductJwtDecoder decoder, URI trustedIssuer) {
        this.decoder = Objects.requireNonNull(decoder);
        this.trustedIssuer = Objects.requireNonNull(trustedIssuer);
    }

    /**
     * 署名済み同一tokenのMFA証拠と現在権限の双方を照合する。
     * introspectionの接続先・認証情報・TLS・timeoutは後続の信頼済みadapterで固定する。
     */
    boolean matches(String accessToken, StaffProductClaim requiredRole,
            Function<String, Map<String, Object>> introspect) {
        try {
            Jwt signed = decoder.decode(accessToken);
            if (!requiredRole.matches(signed, trustedIssuer)
                    || !hasMfaEvidence(SignedJWT.parse(accessToken).getPayload().toJSONObject())) {
                return false;
            }
            Map<String, Object> current = introspect.apply(accessToken);
            return current != null && Boolean.TRUE.equals(current.get("active"))
                    && Objects.equals(signed.getSubject(), current.get("sub"))
                    && Objects.equals("admin", current.get("azp"))
                    && exactAudience(current.get("aud"))
                    && requiredRole.matchesRole(current);
        } catch (RuntimeException | ParseException exception) {
            return false;
        }
    }

    private boolean hasMfaEvidence(Map<String, Object> claims) {
        if (claims == null || !Objects.equals("2", claims.get("acr"))
                || !(claims.get("amr") instanceof List<?> methods)
                || !methods.stream().allMatch(method -> method instanceof String name && !name.isBlank())
                || !methods.contains("pwd") || !methods.contains("otp")) {
            return false;
        }
        long authenticatedAt = numericDate(claims.get("auth_time"));
        long issuedAt = numericDate(claims.get("iat"));
        return authenticatedAt > 0 && authenticatedAt <= issuedAt;
    }

    private boolean exactAudience(Object audience) {
        return Objects.equals("product-api", audience) || List.of("product-api").equals(audience);
    }

    private long numericDate(Object claim) {
        if (!(claim instanceof Number number)) {
            throw new IllegalArgumentException("Invalid staff authentication date");
        }
        return new BigDecimal(number.toString()).longValueExact();
    }
}
