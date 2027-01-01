package com.netakiryosuke.productmaster.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;

public final class CoreCostJwtValidator implements OAuth2TokenValidator<Jwt> {
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofMinutes(5);
    private final JwtIssuerValidator issuerValidator;
    private final Set<String> subjects;
    private final Clock clock;

    public CoreCostJwtValidator(String issuer, Set<String> subjects, Clock clock) {
        this.issuerValidator = new JwtIssuerValidator(issuer);
        this.subjects = Set.copyOf(subjects);
        this.clock = clock;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        try {
            return validateClaims(jwt) ? OAuth2TokenValidatorResult.success() : invalid();
        } catch (RuntimeException exception) {
            return invalid();
        }
    }

    private boolean validateClaims(Jwt jwt) {
        Instant now = clock.instant();
        Instant issuedAt = jwt.getIssuedAt();
        Instant expiresAt = jwt.getExpiresAt();
        Instant notBefore = jwt.getNotBefore();
        Object subject = jwt.getClaims().get("sub");
        return !issuerValidator.validate(jwt).hasErrors()
                && Objects.equals(jwt.getHeaders().get("alg"), "RS256")
                && Objects.equals(jwt.getClaims().get("typ"), "Bearer")
                && Objects.equals(jwt.getClaims().get("azp"), "core-product-cost")
                && List.of("product-internal").equals(jwt.getAudience())
                && subject instanceof String value && subjects.contains(value)
                && Objects.equals(jwt.getClaims().get("scope"), "core.cost.read")
                && issuedAt != null && expiresAt != null
                && issuedAt.isAfter(Instant.EPOCH)
                && !issuedAt.isAfter(now)
                && expiresAt.isAfter(now)
                && expiresAt.isAfter(issuedAt)
                && Duration.between(issuedAt, expiresAt).compareTo(MAX_TOKEN_LIFETIME) <= 0
                && (!jwt.getClaims().containsKey("nbf") || (notBefore != null && !notBefore.isAfter(now)));
    }

    private static OAuth2TokenValidatorResult invalid() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }
}
