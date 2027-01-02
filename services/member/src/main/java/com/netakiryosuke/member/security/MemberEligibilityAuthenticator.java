package com.netakiryosuke.member.security;

import com.nimbusds.jose.JWSObject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestTemplate;

public final class MemberEligibilityAuthenticator {
    private static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    private static final String EC_SCOPE = "ec.member.eligibility";
    private static final String POINT_SCOPE = "point.member.eligibility";
    private final boolean enabled;
    private final String issuer;
    private final String ecClientId;
    private final String ecSubject;
    private final String pointClientId;
    private final String pointSubject;
    private final Clock clock;
    private final JwtDecoder decoder;

    public MemberEligibilityAuthenticator(boolean enabled, String issuer, String ecClientId, String ecSubject,
            String pointClientId, String pointSubject, Clock clock) {
        if (enabled && (!validIssuer(issuer) || !configured(ecClientId) || !configured(ecSubject)
                || !configured(pointClientId) || !configured(pointSubject)
                || Objects.equals(ecClientId, pointClientId) || Objects.equals(ecSubject, pointSubject))) {
            throw new IllegalArgumentException("会員資格機械認証の設定が不正です");
        }
        this.enabled = enabled;
        this.issuer = issuer;
        this.ecClientId = ecClientId;
        this.ecSubject = ecSubject;
        this.pointClientId = pointClientId;
        this.pointSubject = pointSubject;
        this.clock = Objects.requireNonNull(clock);
        this.decoder = createDecoder();
    }

    public VerifiedMemberMachineAuthentication authenticate(String bearerToken) {
        Jwt jwt = decoder.decode(bearerToken);
        try {
            if (!rawClaimsValid(JWSObject.parse(bearerToken).getPayload().toJSONObject())) {
                throw invalid();
            }
        } catch (ParseException exception) {
            throw invalid();
        }
        String scope = permittedScope(jwt);
        if (scope == null) {
            throw invalid();
        }
        return new VerifiedMemberMachineAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority("SCOPE_" + scope))));
    }

    private JwtDecoder createDecoder() {
        if (!enabled) {
            return token -> {
                throw invalid();
            };
        }
        NimbusJwtDecoder verifier = NimbusJwtDecoder.withJwkSetUri(issuer + "/protocol/openid-connect/certs")
                .jwsAlgorithm(SignatureAlgorithm.RS256).restOperations(jwksRestOperations()).build();
        MappedJwtClaimSetConverter defaults = MappedJwtClaimSetConverter.withDefaults(Map.of());
        verifier.setClaimSetConverter(claims -> {
            for (String name : List.of("iss", "azp", "sub", "typ", "scope")) {
                if (!(claims.get(name) instanceof String)) {
                    throw invalid();
                }
            }
            return defaults.convert(claims);
        });
        verifier.setJwtValidator(jwt -> permittedScope(jwt) != null
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token")));
        return verifier;
    }

    private String permittedScope(Jwt jwt) {
        try {
            if (!enabled || !Objects.equals(jwt.getHeaders().get("alg"), "RS256")
                    || jwt.getIssuer() == null || !Objects.equals(issuer, jwt.getIssuer().toString())
                    || !List.of("member-internal").equals(jwt.getAudience())
                    || !Objects.equals(jwt.getClaims().get("typ"), "Bearer") || !validTime(jwt)) {
                return null;
            }
            Object client = jwt.getClaims().get("azp");
            Object subject = jwt.getClaims().get("sub");
            Object scope = jwt.getClaims().get("scope");
            if (Objects.equals(client, ecClientId) && Objects.equals(subject, ecSubject)
                    && Objects.equals(scope, EC_SCOPE)) {
                return EC_SCOPE;
            }
            if (Objects.equals(client, pointClientId)
                    && Objects.equals(subject, pointSubject) && Objects.equals(scope, POINT_SCOPE)) {
                return POINT_SCOPE;
            }
        } catch (IllegalArgumentException | ClassCastException exception) {
            return null;
        }
        return null;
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

    private static boolean configured(String value) {
        return value != null && !value.isBlank() && Objects.equals(value, value.strip());
    }

    private static boolean validIssuer(String issuer) {
        if (issuer == null) {
            return false;
        }
        try {
            URI uri = URI.create(issuer);
            return (Objects.equals(uri.getScheme(), "https") || (Objects.equals(uri.getScheme(), "http")
                    && Objects.equals(uri.getHost(), "127.0.0.1")))
                    && uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null
                    && uri.getFragment() == null && Objects.equals(uri.getRawPath(), "/realms/m2m")
                    && Objects.equals(uri.toASCIIString(), issuer);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private boolean rawClaimsValid(Map<String, Object> claims) {
        if (claims == null || !Objects.equals(issuer, claims.get("iss"))) {
            return false;
        }
        for (String name : List.of("iss", "azp", "sub", "typ", "scope")) {
            if (!(claims.get(name) instanceof String)) {
                return false;
            }
        }
        Object audience = claims.get("aud");
        if (!(audience instanceof String)
                && (!(audience instanceof List<?> audiences) || audiences.size() != 1
                        || !audiences.stream().allMatch(String.class::isInstance))) {
            return false;
        }
        return validDate(claims.get("iat")) && validDate(claims.get("exp"))
                && (!claims.containsKey("nbf") || validDate(claims.get("nbf")));
    }

    private static boolean validDate(Object value) {
        if (!(value instanceof Long) && !(value instanceof Integer)) {
            return false;
        }
        long seconds = ((Number) value).longValue();
        return seconds >= Long.MIN_VALUE / 1000 && seconds <= Long.MAX_VALUE / 1000;
    }

    private static RestTemplate jwksRestOperations() {
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(3));
        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.getInterceptors().add((request, body, execution) -> {
            ClientHttpResponse response = execution.execute(request, body);
            if (!response.getStatusCode().is2xxSuccessful()) {
                response.close();
                throw new IOException("JWKS request failed");
            }
            return response;
        });
        return restTemplate;
    }

    private static BadJwtException invalid() {
        return new BadJwtException("Invalid member eligibility access token");
    }
}
