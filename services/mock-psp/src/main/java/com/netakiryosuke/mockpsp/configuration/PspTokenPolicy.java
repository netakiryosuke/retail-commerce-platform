package com.netakiryosuke.mockpsp.configuration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

final class PspTokenPolicy implements OAuth2TokenValidator<Jwt> {
    private static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    private static final Set<String> ALLOWED_SCOPES = Set.of("psp.customer.write", "psp.customer.read",
            "psp.method.write", "psp.method.read", "psp.method.verify", "psp.authorize",
            "psp.authorization.read", "psp.void", "psp.capture", "psp.capture.read",
            "psp.refund", "psp.refund.read");

    private final PspSecurityProperties properties;
    private final Clock clock;

    PspTokenPolicy(PspSecurityProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        try {
            if (properties.enabled() && validIdentity(token) && validTime(token) && validScopes(token)) {
                return OAuth2TokenValidatorResult.success();
            }
        } catch (IllegalArgumentException | ClassCastException exception) {
            return invalid();
        }
        return invalid();
    }

    PspAuthentication authenticate(Jwt token) {
        if (validate(token).hasErrors()) {
            throw new InvalidBearerTokenException("Invalid PSP access token");
        }
        List<SimpleGrantedAuthority> authorities = scopes(token).stream()
                .map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope)).toList();
        return new PspAuthentication(properties.merchantId(), authorities);
    }

    private boolean validIdentity(Jwt token) {
        return Objects.equals(token.getHeaders().get("alg"), "RS256") && token.getIssuer() != null && Objects.equals(properties.issuer(), token.getIssuer().toString())
                && List.of("psp-api").equals(token.getAudience())
                && Objects.equals(token.getClaims().get("azp"), "ec-psp")
                && Objects.equals(properties.subject(), token.getClaims().get("sub"))
                && Objects.equals(token.getClaims().get("typ"), "Bearer");
    }

    private boolean validTime(Jwt token) {
        Instant now = clock.instant();
        Instant issued = token.getIssuedAt();
        Instant expires = token.getExpiresAt();
        Instant notBefore = token.getNotBefore();
        return issued != null && expires != null && !issued.isAfter(now)
                && expires.isAfter(now) && expires.isAfter(issued)
                && Duration.between(issued, expires).compareTo(MAX_LIFETIME) <= 0
                && (notBefore == null || !notBefore.isAfter(now));
    }

    private boolean validScopes(Jwt token) {
        List<String> values = scopes(token);
        return !values.isEmpty() && ALLOWED_SCOPES.containsAll(values);
    }

    private static List<String> scopes(Jwt token) {
        Object claim = token.getClaims().get("scope");
        if (!(claim instanceof String value) || value.isBlank()) {
            return List.of();
        }
        return Arrays.asList(value.split(" +", -1));
    }

    private static OAuth2TokenValidatorResult invalid() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }
}
