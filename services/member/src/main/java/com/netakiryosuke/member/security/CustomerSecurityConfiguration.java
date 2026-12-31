package com.netakiryosuke.member.security;

import com.netakiryosuke.member.application.service.CustomerMemberLookup;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.annotation.RequestScope;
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
        decoder.setJwtValidator(new CustomerJwtValidator(properties.issuer(), Clock.systemUTC()));
        return decoder;
    }

    @Bean
    AuthenticatedIdentityProvider authenticatedIdentityProvider(CustomerIssuerProperties properties) {
        RestClient client = RestClient.builder().requestFactory(requestFactory()).build();
        return new KeycloakCustomerIdentityProvider(properties, client);
    }

    @Bean
    @RequestScope
    CustomerMemberLookup customerMemberLookup(AuthenticatedIdentityProvider identityProvider,
            MemberIdentityLinkRepository identityRepository, MemberRepository memberRepository,
            PlatformTransactionManager transactionManager) {
        return new CustomerMemberLookup(identityProvider, identityRepository, memberRepository, transactionManager);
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
