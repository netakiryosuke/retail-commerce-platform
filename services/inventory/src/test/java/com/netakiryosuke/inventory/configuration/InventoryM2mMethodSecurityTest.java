package com.netakiryosuke.inventory.configuration;

import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class InventoryM2mMethodSecurityTest {
    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("同じscope名だけ持つ一般JWT認証は専用Method Securityを通過しない")
    void separatesDedicatedAuthenticationFromGenericJwt() {
        // Given
        Jwt genericJwt = Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .subject("fixture-subject").build();
        JwtAuthenticationToken genericAuthentication = new JwtAuthenticationToken(
                genericJwt, List.of(new SimpleGrantedAuthority("SCOPE_ec.inventory.read")));
        // When・Then
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(TestConfiguration.class)) {
            ReadFixture fixture = context.getBean(ReadFixture.class);
            SecurityContextHolder.getContext().setAuthentication(genericAuthentication);
            Assertions.assertThatExceptionOfType(AccessDeniedException.class).isThrownBy(fixture::lookup);
            SecurityContextHolder.getContext().setAuthentication(new InventoryM2mAuthentication());
            Assertions.assertThat(fixture.lookup()).isEqualTo("fixture");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    static class TestConfiguration {
        @Bean
        ReadFixture readFixture() {
            return new ReadFixture();
        }
    }

    static class ReadFixture {
        @PreAuthorize("""
                authentication instanceof T(com.netakiryosuke.inventory.configuration.InventoryM2mAuthentication)
                and hasAuthority('SCOPE_ec.inventory.read')
                """)
        public String lookup() {
            return "fixture";
        }
    }
}
