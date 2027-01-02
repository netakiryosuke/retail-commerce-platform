package com.netakiryosuke.inventory.configuration;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
import org.springframework.http.MediaType;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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
    void exposesOnlyAnonymousHealth() throws Exception {
        // Given
        // When
        MvcTestResult health = mvc.get().uri("/actuator/health").exchange();
        MvcTestResult postHealth = mvc.post().uri("/actuator/health").exchange();
        MvcTestResult business = mvc.get().uri("/inventory-fixture").exchange();
        // Then
        Assertions.assertThat(health).hasStatusOk();
        String postHealthInstance = assertProblem(postHealth, 401, "Unauthorized",
                "Authentication is required.", "UNAUTHORIZED");
        String businessInstance = assertProblem(business, 401, "Unauthorized",
                "Authentication is required.", "UNAUTHORIZED");
        Assertions.assertThat(postHealthInstance).isNotEqualTo(businessInstance);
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
        MvcTestResult forbidden = mvc.get().uri("/inventory-fixture?private=fixture-query")
                .header(HttpHeaders.AUTHORIZATION, "Bearer normal-fixture")
                .header("X-Correlation-Id", "fixture-correlation").exchange();
        MvcTestResult rejected = mvc.get().uri("/inventory-fixture?private=fixture-query")
                .header(HttpHeaders.AUTHORIZATION, "Bearer rejected-fixture")
                .header("X-Correlation-Id", "fixture-correlation").exchange();
        MvcTestResult directError = mvc.get().uri("/error?private=fixture-query")
                .header(HttpHeaders.AUTHORIZATION, "Bearer normal-fixture").exchange();
        MvcTestResult repeatedForbidden = mvc.get().uri("/inventory-fixture")
                .header(HttpHeaders.AUTHORIZATION, "Bearer normal-fixture").exchange();
        MvcTestResult repeatedRejected = mvc.get().uri("/inventory-fixture")
                .header(HttpHeaders.AUTHORIZATION, "Bearer rejected-fixture").exchange();
        // Then
        String forbiddenInstance = assertProblem(forbidden, 403, "Forbidden",
                "The requested operation is not permitted.", "FORBIDDEN");
        String rejectedInstance = assertProblem(rejected, 401, "Unauthorized",
                "Authentication is required.", "UNAUTHORIZED");
        String directErrorInstance = assertProblem(directError, 403, "Forbidden",
                "The requested operation is not permitted.", "FORBIDDEN");
        String repeatedForbiddenInstance = assertProblem(repeatedForbidden, 403, "Forbidden",
                "The requested operation is not permitted.", "FORBIDDEN");
        String repeatedRejectedInstance = assertProblem(repeatedRejected, 401, "Unauthorized",
                "Authentication is required.", "UNAUTHORIZED");
        Assertions.assertThat(List.of(forbiddenInstance, rejectedInstance, directErrorInstance, repeatedForbiddenInstance,
                repeatedRejectedInstance)).doesNotHaveDuplicates();
        Assertions.assertThat(businessCalls.get()).isZero();
    }

    private String assertProblem(MvcTestResult result, int status, String title, String detail, String code)
            throws Exception {
        Assertions.assertThat(result).hasStatus(status).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (status == 401) {
            Assertions.assertThat(result).hasHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        } else {
            Assertions.assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).isNull();
        }
        MediaType contentType = MediaType.parseMediaType(result.getResponse().getContentType());
        Assertions.assertThat(contentType.getType()).isEqualTo("application");
        Assertions.assertThat(contentType.getSubtype()).isEqualTo("problem+json");
        String body = result.getResponse().getContentAsString();
        JsonNode json = JsonMapper.builder().build().readTree(body);
        Assertions.assertThat(json.isObject()).isTrue();
        Assertions.assertThat(json.size()).isEqualTo(7);
        Assertions.assertThat(json.path("type").asText()).isEqualTo("about:blank");
        Assertions.assertThat(json.path("title").asText()).isEqualTo(title);
        Assertions.assertThat(json.path("status").isIntegralNumber()).isTrue();
        Assertions.assertThat(json.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(json.path("detail").asText()).isEqualTo(detail);
        Assertions.assertThat(json.path("code").asText()).isEqualTo(code);
        String instance = json.path("instance").asText();
        Assertions.assertThat(instance).startsWith("urn:uuid:");
        String occurrence = instance.substring("urn:uuid:".length());
        String correlation = json.path("correlationId").asText();
        for (String value : List.of(occurrence, correlation)) {
            UUID uuid = UUID.fromString(value);
            Assertions.assertThat(uuid.toString()).isEqualTo(value);
            Assertions.assertThat(uuid.version()).isEqualTo(4);
            Assertions.assertThat(uuid.variant()).isEqualTo(2);
        }
        Assertions.assertThat(occurrence).isNotEqualTo(correlation);
        Assertions.assertThat(body).doesNotContain("fixture-private-detail", "rejected-fixture", "normal-fixture",
                "fixture-subject", "issuer.example", "inventory-fixture", "fixture-query", "fixture-correlation");
        return instance;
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
