package com.netakiryosuke.mockpsp.configuration;

import java.time.Clock;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@SpringJUnitWebConfig(PspSecurityConfigurationTest.TestConfiguration.class)
@TestPropertySource(properties = "psp.security.enabled=false")
class PspSecurityConfigurationTest {
    @Autowired
    private WebApplicationContext context;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    private MockMvcTester mvc;

    @BeforeEach
    void prepare() {
        mvc = MockMvcTester.create(MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain).build());
    }

    @Test
    @DisplayName("既定状態のHTTPはGETヘルスだけ許可し他のパス・メソッドを拒否")
    void exposesOnlyHealth() throws Exception {
        // Given
        String healthPath = "/actuator/health";
        // When
        MvcTestResult health = mvc.get().uri(healthPath).exchange();
        MvcTestResult postHealth = mvc.post().uri(healthPath).exchange();
        MvcTestResult info = mvc.get().uri("/actuator/info").exchange();
        MvcTestResult authorizations = mvc.get().uri("/authorizations").exchange();
        // Then
        Assertions.assertThat(health).hasStatusOk();
        Assertions.assertThat(postHealth).hasStatus(401);
        Assertions.assertThat(info).hasStatus(401);
        Assertions.assertThat(authorizations).hasStatus(401)
                .hasHeader("WWW-Authenticate", "Bearer").hasHeader("Cache-Control", "no-store");
    }

    @Test
    @DisplayName("無効化時はBearer付きリクエストを認証しない")
    void disabledAuthenticationRejectsBearer() throws Exception {
        // Given
        String bearer = "Bearer fixture-token";
        // When
        MvcTestResult result = mvc.get().uri("/authorizations").header("Authorization", bearer).exchange();
        // Then
        Assertions.assertThat(result).hasStatus(401).hasHeader("WWW-Authenticate", "Bearer");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(PspSecurityConfiguration.class)
    static class TestConfiguration {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        HealthFixture healthFixture() {
            return new HealthFixture();
        }
    }

    @RestController
    static class HealthFixture {
        @GetMapping("/actuator/health")
        String health() {
            return "UP";
        }
    }
}
