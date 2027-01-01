package com.netakiryosuke.productmaster.configuration;

import jakarta.servlet.Filter;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;


class SecurityConfigurationTest {
    private AnnotationConfigWebApplicationContext activeContext;

    @AfterEach
    void closeContext() {
        if (activeContext != null) {
            activeContext.close();
        }
    }

    @Test
    @DisplayName("専用issuer未設定時は汎用JWT decoderが存在しても認証に使用しない")
    void doesNotFallBackToGenericDecoder() throws Exception {
        // Given
        AnnotationConfigWebApplicationContext context = context();
        MockMvcTester mvc = mvc(context);
        AtomicInteger genericCalls = context.getBean(AtomicInteger.class);

        // When
        MvcTestResult health = mvc.get().uri("/actuator/health").exchange();
        MvcTestResult unauthorized = mvc.get().uri("/not-exposed")
                .header(HttpHeaders.AUTHORIZATION, "Bearer generic-token-fixture").exchange();
        MvcTestResult nonGetHealth = mvc.post().uri("/actuator/health").exchange();

        // Then
        Assertions.assertThat(health.getResponse().getStatus()).isEqualTo(200);
        assertProblem(unauthorized, 401, "UNAUTHORIZED");
        assertProblem(nonGetHealth, 401, "UNAUTHORIZED");
        Assertions.assertThat(genericCalls.get()).isZero();
        Assertions.assertThat(context.getBeansOfType(CoreCostJwtDecoder.class)).isEmpty();
    }

    @Test
    @DisplayName("専用decoderだけで認証し、正当なM2Mもhealth以外は公開せず403とする")
    void usesOnlyDedicatedDecoderAndDeniesAllBusinessRoutes() throws Exception {
        // Given
        AnnotationConfigWebApplicationContext context = context(DedicatedDecoderConfiguration.class);
        MockMvcTester mvc = mvc(context);

        // When
        MvcTestResult noToken = mvc.get().uri("/not-exposed?private=fixture-secret").exchange();
        MvcTestResult invalid = mvc.get().uri("/not-exposed")
                .header(HttpHeaders.AUTHORIZATION, "Bearer rejected-token").exchange();
        MvcTestResult forbidden = mvc.get().uri("/not-exposed")
                .header(HttpHeaders.AUTHORIZATION, "Bearer accepted-token").exchange();
        MvcTestResult nonGetHealth = mvc.post().uri("/actuator/health")
                .header(HttpHeaders.AUTHORIZATION, "Bearer accepted-token").exchange();

        // Then
        assertProblem(noToken, 401, "UNAUTHORIZED");
        assertProblem(invalid, 401, "UNAUTHORIZED");
        assertProblem(forbidden, 403, "FORBIDDEN");
        assertProblem(nonGetHealth, 403, "FORBIDDEN");
        Assertions.assertThat(instance(noToken)).isNotEqualTo(instance(invalid));
        Assertions.assertThat(context.getBean(AtomicInteger.class).get()).isZero();
        Assertions.assertThat(noToken.getResponse().getContentAsString()).doesNotContain("fixture-secret", "/not-exposed");
        Assertions.assertThat(invalid.getResponse().getContentAsString()).doesNotContain("rejected-token", "fixture-decoder-secret");
    }

    private AnnotationConfigWebApplicationContext context(Class<?>... additional) {
        AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext();
        activeContext = context;
        context.setServletContext(new MockServletContext());
        context.register(WebConfiguration.class, SecurityConfiguration.class, CoreCostDecoderConfiguration.class);
        if (additional.length > 0) {
            context.register(additional);
        }
        context.refresh();
        return context;
    }

    private MockMvcTester mvc(AnnotationConfigWebApplicationContext context) {
        return MockMvcTester.from(context, builder ->
                builder.addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build());
    }

    private void assertProblem(MvcTestResult result, int status, String code) throws Exception {
        MockHttpServletResponse response = result.getResponse();
        JsonNode json = JsonMapper.builder().build().readTree(response.getContentAsString());
        Assertions.assertThat(response.getStatus()).isEqualTo(status);
        Assertions.assertThat(response.getContentType()).startsWith("application/problem+json");
        Assertions.assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        Assertions.assertThat(json.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(json.path("type").asText()).isEqualTo("about:blank");
        Assertions.assertThat(json.path("title").asText()).isEqualTo(status == 401 ? "Unauthorized" : "Forbidden");
        Assertions.assertThat(json.path("detail").asText()).isEqualTo(status == 401
                ? "Authentication is required." : "The requested operation is not permitted.");
        Assertions.assertThat(json.path("code").asText()).isEqualTo(code);
        Assertions.assertThat(UUID.fromString(json.path("correlationId").asText()).version()).isEqualTo(4);
        Assertions.assertThat(json.path("instance").asText()).startsWith("urn:uuid:");
        Assertions.assertThat(UUID.fromString(instance(result).substring("urn:uuid:".length())).version()).isEqualTo(4);
        if (status == 401) {
            Assertions.assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        }
    }

    private String instance(MvcTestResult result) throws Exception {
        return JsonMapper.builder().build().readTree(result.getResponse().getContentAsString()).path("instance").asText();
    }

    private static Jwt acceptedJwt(String token) {
        return Jwt.withTokenValue(token).header("alg", "RS256")
                .subject("fixture-service-account").issuedAt(Instant.now().minusSeconds(1))
                .expiresAt(Instant.now().plusSeconds(60)).claim("scope", "core.cost.read").build();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    static class WebConfiguration {
        @Bean
        JsonMapper jsonMapper() {
            return (JsonMapper) new JacksonJsonHttpMessageConverter().getMapper();
        }

        @Bean
        AtomicInteger genericCalls() {
            return new AtomicInteger();
        }

        @Bean
        JwtDecoder genericJwtDecoder(AtomicInteger genericCalls) {
            return token -> {
                genericCalls.incrementAndGet();
                return acceptedJwt(token);
            };
        }

        @Bean
        HealthController healthController() {
            return new HealthController();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class DedicatedDecoderConfiguration {
        @Bean
        CoreCostJwtDecoder dedicatedJwtDecoder() {
            return new CoreCostJwtDecoder(token -> {
                if (!Objects.equals(token, "accepted-token")) {
                    throw new BadJwtException("fixture-decoder-secret");
                }
                return acceptedJwt(token);
            });
        }
    }

    @TestComponent
    @RestController
    static class HealthController {
        @GetMapping("/actuator/health")
        String health() {
            return "UP";
        }
    }
}
