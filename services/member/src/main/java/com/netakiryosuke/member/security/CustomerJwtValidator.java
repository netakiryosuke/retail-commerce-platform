package com.netakiryosuke.member.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;

public final class CustomerJwtValidator implements OAuth2TokenValidator<Jwt> {
    private final JwtIssuerValidator issuerValidator;
    private final JwtTimestampValidator timestampValidator;
    private final Clock clock;

    public CustomerJwtValidator(String issuer, Clock clock) {
        this.issuerValidator = new JwtIssuerValidator(issuer);
        this.clock = clock;
        this.timestampValidator = new JwtTimestampValidator(Duration.ZERO);
        timestampValidator.setClock(clock);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        try {
            return validateClaims(jwt);
        } catch (RuntimeException exception) {
            return invalid();
        }
    }

    private OAuth2TokenValidatorResult validateClaims(Jwt jwt) {
        if (issuerValidator.validate(jwt).hasErrors() || timestampValidator.validate(jwt).hasErrors()) {
            return invalid();
        }
        Instant issuedAt = jwt.getIssuedAt();
        Instant expiresAt = jwt.getExpiresAt();
        List<String> audience = jwt.getAudience();
        Object subject = jwt.getClaims().get("sub");
        if (!Objects.equals(jwt.getHeaders().get("alg"), "RS256") || !Objects.equals(jwt.getClaims().get("typ"), "Bearer")
                || !Objects.equals(jwt.getClaims().get("azp"), "storefront") || audience == null
                || !audience.contains("member-api") || !validIdentity(subject, 255)
                || !validIdentity(jwt.getClaims().get("sid"), 1024)
                || issuedAt == null || expiresAt == null || !issuedAt.isBefore(expiresAt)
                || !issuedAt.isAfter(Instant.EPOCH) || issuedAt.isAfter(clock.instant().plusSeconds(5))
                || !expiresAt.isAfter(clock.instant())) {
            return invalid();
        }
        Object scope = jwt.getClaims().get("scope");
        if (!(scope instanceof String scopeText)) {
            return invalid();
        }
        Set<String> scopes = Arrays.stream(scopeText.split(" ")).collect(Collectors.toUnmodifiableSet());
        return scopes.contains("openid") && scopes.contains("email")
                ? OAuth2TokenValidatorResult.success() : invalid();
    }

    private static boolean validIdentity(Object identity, int maxCodePoints) {
        return identity instanceof String value && !value.isBlank()
                && value.codePointCount(0, value.length()) <= maxCodePoints
                && value.codePoints().noneMatch(codePoint -> codePoint == 0
                || (codePoint >= 0xD800 && codePoint <= 0xDFFF));
    }

    private static OAuth2TokenValidatorResult invalid() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }
}
