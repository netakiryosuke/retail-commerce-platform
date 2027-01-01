package com.netakiryosuke.inventory.configuration;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@SpringJUnitWebConfig(InventorySecurityConfigurationTest.TestConfiguration.class)
@TestPropertySource(properties = {
        "inventory.security.ec-m2m.enabled=true",
        "inventory.security.ec-m2m.issuer=https://issuer.example/realms/m2m",
        "inventory.security.ec-m2m.subjects[0]=fixture-subject"
})
class InventorySecurityConfigurationTest {
    @Autowired
    private WebApplicationContext context;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private AtomicInteger businessCalls;

    @MockitoBean
    private InventoryM2mJwtDecoder decoder;

    private MockMvcTester mvc;

    @BeforeEach
    void prepare() {
        businessCalls.set(0);
        mvc = MockMvcTester.create(MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain).build());
    }

    @Test
    @DisplayName("ヘルスGETのみ匿名で許可し、業務パスと別メソッドに到達させない")
    void exposesOnlyAnonymousHealth() {
        // Given
        // When
        MvcTestResult health = mvc.get().uri("/actuator/health").exchange();
        MvcTestResult postHealth = mvc.post().uri("/actuator/health").exchange();
        MvcTestResult business = mvc.get().uri("/inventory-fixture").exchange();
        // Then
        Assertions.assertThat(health).hasStatusOk();
        Assertions.assertThat(postHealth).hasStatus(401);
        Assertions.assertThat(business).hasStatus(401)
                .hasHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Assertions.assertThat(businessCalls.get()).isZero();
        Mockito.verifyNoInteractions(decoder);
    }

    @Test
    @DisplayName("専用tokenが正しくても業務APIは公開せず、失敗理由を応答へ漏らさない")
    void deniesAllBusinessRoutesWithAuthenticatedToken() throws Exception {
        // Given
        Instant now = Instant.now();
        Jwt token = Jwt.withTokenValue("normal-fixture").header("alg", "RS256")
                .issuer("https://issuer.example/realms/m2m").subject("fixture-subject")
                .audience(List.of("inventory-api")).issuedAt(now.minusSeconds(1)).expiresAt(now.plusSeconds(60))
                .claim("azp", "ec-inventory").claim("typ", "Bearer").claim("scope", "ec.inventory.read").build();
        Mockito.when(decoder.decode("normal-fixture")).thenReturn(token);
        Mockito.when(decoder.decode("rejected-fixture")).thenThrow(new BadJwtException("fixture-private-detail"));
        // When
        MvcTestResult forbidden = mvc.get().uri("/inventory-fixture")
                .header(HttpHeaders.AUTHORIZATION, "Bearer normal-fixture").exchange();
        MvcTestResult rejected = mvc.get().uri("/inventory-fixture")
                .header(HttpHeaders.AUTHORIZATION, "Bearer rejected-fixture").exchange();
        // Then
        Assertions.assertThat(forbidden).hasStatus(403).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Assertions.assertThat(rejected).hasStatus(401).hasHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        Assertions.assertThat(forbidden.getResponse().getContentType()).startsWith("application/problem+json");
        Assertions.assertThat(rejected.getResponse().getContentType()).startsWith("application/problem+json");
        Assertions.assertThat(rejected.getResponse().getContentAsString())
                .contains("UNAUTHORIZED").doesNotContain("fixture-private-detail", "rejected-fixture");
        Assertions.assertThat(forbidden.getResponse().getContentAsString())
                .contains("FORBIDDEN").doesNotContain("normal-fixture", "fixture-subject");
        Assertions.assertThat(businessCalls.get()).isZero();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import({InventoryClockConfiguration.class, InventorySecurityConfiguration.class,
            InventoryM2mTokenPolicy.class, InventoryM2mJwtDecoder.class})
    static class TestConfiguration {
        @Bean
        AtomicInteger businessCalls() {
            return new AtomicInteger();
        }

        @Bean
        HttpFixture httpFixture(AtomicInteger calls) {
            return new HttpFixture(calls);
        }
    }

    @RestController
    static class HttpFixture {
        private final AtomicInteger calls;

        HttpFixture(AtomicInteger calls) {
            this.calls = calls;
        }

        @GetMapping("/actuator/health")
        String health() {
            return "UP";
        }

        @GetMapping("/inventory-fixture")
        String business() {
            calls.incrementAndGet();
            return "unreachable";
        }
    }
}
