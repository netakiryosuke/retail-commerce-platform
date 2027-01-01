package com.netakiryosuke.productmaster.configuration;

import com.netakiryosuke.productmaster.security.CoreCostJwtValidator;
import com.nimbusds.jwt.SignedJWT;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "product.security.core-cost", name = "issuer")
class CoreCostDecoderConfiguration {
    @Bean
    CoreCostJwtDecoder coreCostJwtDecoder(Environment environment) {
        CoreCostSecurityProperties properties = CoreCostSecurityProperties.bind(environment);
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(3));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri().toString())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(factory))
                .build();
        decoder.setJwtValidator(new CoreCostJwtValidator(properties.issuer(), properties.subjects(), Clock.systemUTC()));
        return new CoreCostJwtDecoder(token -> decode(decoder, token, properties.issuer()));
    }

    private Jwt decode(NimbusJwtDecoder decoder, String token, String issuer) {
        Jwt verified = decoder.decode(token);
        Map<String, Object> claims;
        try {
            claims = SignedJWT.parse(token).getPayload().toJSONObject();
        } catch (ParseException exception) {
            throw new BadJwtException("Invalid M2M claims");
        }
        if (claims == null || !hasStringClaims(claims, issuer) || !hasNumericDates(claims)) {
            throw new BadJwtException("Invalid M2M claims");
        }
        return verified;
    }

    private boolean hasStringClaims(Map<String, Object> claims, String issuer) {
        Object audience = claims.get("aud");
        return Objects.equals(claims.get("iss"), issuer) && claims.get("sub") instanceof String
                && claims.get("azp") instanceof String && claims.get("scope") instanceof String
                && claims.get("typ") instanceof String
                && (audience instanceof String || (audience instanceof Collection<?> values
                        && values.stream().allMatch(String.class::isInstance)));
    }

    private boolean hasNumericDates(Map<String, Object> claims) {
        return isRepresentableNumericDate(claims.get("iat")) && isRepresentableNumericDate(claims.get("exp"))
                && (!claims.containsKey("nbf") || isRepresentableNumericDate(claims.get("nbf")));
    }

    private boolean isRepresentableNumericDate(Object claim) {
        if (!(claim instanceof Number number)) {
            return false;
        }
        try {
            long seconds = new BigDecimal(number.toString()).longValueExact();
            Math.multiplyExact(seconds, 1000);
            return true;
        } catch (ArithmeticException | NumberFormatException exception) {
            return false;
        }
    }
}
