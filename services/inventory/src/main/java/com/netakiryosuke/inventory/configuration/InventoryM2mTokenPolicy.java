package com.netakiryosuke.inventory.configuration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

@Component
final class InventoryM2mTokenPolicy implements OAuth2TokenValidator<Jwt> {
    private static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    private final InventoryM2mSecurityProperties properties;
    private final Clock clock;

    InventoryM2mTokenPolicy(Environment environment, Clock clock) {
        this.properties = InventoryM2mSecurityProperties.bind(environment);
        this.clock = clock;
    }

    InventoryM2mSecurityProperties properties() {
        return properties;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        try {
            if (properties.enabled() && validIdentity(token) && validTime(token)) {
                return OAuth2TokenValidatorResult.success();
            }
        } catch (RuntimeException exception) {
            return invalid();
        }
        return invalid();
    }

    InventoryM2mAuthentication authenticate(Jwt token) {
        if (validate(token).hasErrors()) {
            throw new InvalidBearerTokenException("Invalid inventory M2M access token");
        }
        return new InventoryM2mAuthentication();
    }

    private boolean validIdentity(Jwt token) {
        Object subject = token.getClaims().get("sub");
        return Objects.equals(token.getHeaders().get("alg"), "RS256")
                && token.getIssuer() != null && Objects.equals(properties.issuer(), token.getIssuer().toString())
                && List.of("inventory-api").equals(token.getAudience())
                && Objects.equals(token.getClaims().get("azp"), "ec-inventory")
                && subject instanceof String value && properties.subjects().contains(value)
                && Objects.equals(token.getClaims().get("typ"), "Bearer")
                && Objects.equals(token.getClaims().get("scope"), "ec.inventory.read");
    }

    private boolean validTime(Jwt token) {
        Instant now = clock.instant();
        Instant issued = token.getIssuedAt();
        Instant expires = token.getExpiresAt();
        Instant notBefore = token.getNotBefore();
        return issued != null && expires != null && issued.isAfter(Instant.EPOCH) && !issued.isAfter(now)
                && expires.isAfter(now) && expires.isAfter(issued)
                && Duration.between(issued, expires).compareTo(MAX_LIFETIME) <= 0
                && (!token.getClaims().containsKey("nbf") || (notBefore != null && !notBefore.isAfter(now)));
    }

    private static OAuth2TokenValidatorResult invalid() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }
}
