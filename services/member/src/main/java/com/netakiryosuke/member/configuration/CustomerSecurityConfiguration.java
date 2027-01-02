package com.netakiryosuke.member.configuration;

import com.netakiryosuke.member.security.CustomerJwt;
import com.netakiryosuke.member.security.CustomerJwtValidator;
import com.netakiryosuke.member.security.KeycloakCustomerIdentityProvider;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
@EnableConfigurationProperties(CustomerIssuerProperties.class)
class CustomerSecurityConfiguration {
    @Bean
    @CustomerJwt
    JwtDecoder customerJwtDecoder(CustomerIssuerProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri().toString())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(requestFactory()))
                .build();
        MappedJwtClaimSetConverter defaults = MappedJwtClaimSetConverter.withDefaults(Map.of());
        decoder.setClaimSetConverter(claims -> {
            if (!Objects.equals(properties.issuer(), claims.get("iss"))) {
                throw new BadJwtException("Invalid customer access token");
            }
            return defaults.convert(claims);
        });
        decoder.setJwtValidator(new CustomerJwtValidator(properties.issuer(), Clock.systemUTC()));
        return decoder;
    }

    @Bean
    KeycloakCustomerIdentityProvider authenticatedIdentityProvider(CustomerIssuerProperties properties) {
        RestClient client = RestClient.builder().requestFactory(requestFactory()).build();
        return new KeycloakCustomerIdentityProvider(properties.issuer(), properties.userInfoUri(), client);
    }

    private JdkClientHttpRequestFactory requestFactory() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(3));
        return factory;
    }
}
