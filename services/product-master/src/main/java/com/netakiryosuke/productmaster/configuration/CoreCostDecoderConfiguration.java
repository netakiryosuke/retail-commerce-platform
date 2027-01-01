package com.netakiryosuke.productmaster.configuration;

import com.netakiryosuke.productmaster.security.CoreCostJwtValidator;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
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
        MappedJwtClaimSetConverter defaults = MappedJwtClaimSetConverter.withDefaults(Map.of());
        decoder.setClaimSetConverter(claims -> {
            if (!hasStringClaims(claims)) {
                throw new BadJwtException("Invalid M2M claims");
            }
            return defaults.convert(claims);
        });
        decoder.setJwtValidator(new CoreCostJwtValidator(properties.issuer(), properties.subjects(), Clock.systemUTC()));
        return new CoreCostJwtDecoder(decoder);
    }

    private boolean hasStringClaims(Map<String, Object> claims) {
        Object audience = claims.get("aud");
        return claims.get("iss") instanceof String && claims.get("sub") instanceof String
                && claims.get("azp") instanceof String && claims.get("scope") instanceof String
                && claims.get("typ") instanceof String
                && (audience instanceof String || (audience instanceof Collection<?> values
                        && values.stream().allMatch(String.class::isInstance)));
    }
}
