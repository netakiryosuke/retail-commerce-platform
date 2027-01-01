package com.netakiryosuke.productmaster.configuration;

import jakarta.servlet.Filter;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SecurityConfigurationTest {
    @Test
    @DisplayName("専用issuer未設定時は汎用JWT decoderが存在しても認証に使用しない")
    void doesNotFallBackToGenericDecoder() throws Exception {
        // Given
        try (var context = context()) {
            MockMvc mvc = mvc(context);
            AtomicInteger genericCalls = context.getBean(AtomicInteger.class);

            // When
            mvc.perform(get("/actuator/health")).andExpect(status().isOk());
            MvcResult unauthorized = mvc.perform(get("/not-exposed")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer generic-token-fixture")).andReturn();
            MvcResult nonGetHealth = mvc.perform(post("/actuator/health")).andReturn();

            // Then
            assertProblem(unauthorized, 401, "UNAUTHORIZED");
            assertProblem(nonGetHealth, 401, "UNAUTHORIZED");
            assertThat(genericCalls.get()).isZero();
            assertThat(context.getBeansOfType(CoreCostJwtDecoder.class)).isEmpty();
        }
    }

    @Test
    @DisplayName("専用decoderだけで認証し、正当なM2Mもhealth以外は公開せず403とする")
    void usesOnlyDedicatedDecoderAndDeniesAllBusinessRoutes() throws Exception {
        // Given
        try (var context = context(DedicatedDecoderConfiguration.class)) {
            MockMvc mvc = mvc(context);

            // When
            MvcResult noToken = mvc.perform(get("/not-exposed?private=fixture-secret")).andReturn();
            MvcResult invalid = mvc.perform(get("/not-exposed")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer rejected-token")).andReturn();
            MvcResult forbidden = mvc.perform(get("/not-exposed")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer accepted-token")).andReturn();
            MvcResult nonGetHealth = mvc.perform(post("/actuator/health")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer accepted-token")).andReturn();

            // Then
            assertProblem(noToken, 401, "UNAUTHORIZED");
            assertProblem(invalid, 401, "UNAUTHORIZED");
            assertProblem(forbidden, 403, "FORBIDDEN");
            assertProblem(nonGetHealth, 403, "FORBIDDEN");
            assertThat(instance(noToken)).isNotEqualTo(instance(invalid));
            assertThat(context.getBean(AtomicInteger.class).get()).isZero();
            assertThat(noToken.getResponse().getContentAsString()).doesNotContain("fixture-secret", "/not-exposed");
            assertThat(invalid.getResponse().getContentAsString()).doesNotContain("rejected-token", "fixture-decoder-secret");
        }
    }

    private AnnotationConfigWebApplicationContext context(Class<?>... additional) {
        var context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(WebConfiguration.class, SecurityConfiguration.class, CoreCostDecoderConfiguration.class);
        if (additional.length > 0) {
            context.register(additional);
        }
        context.refresh();
        return context;
    }

    private MockMvc mvc(AnnotationConfigWebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private void assertProblem(MvcResult result, int status, String code) throws Exception {
        var response = result.getResponse();
        var json = JsonMapper.builder().build().readTree(response.getContentAsString());
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(json.path("status").asInt()).isEqualTo(status);
        assertThat(json.path("type").asText()).isEqualTo("about:blank");
        assertThat(json.path("title").asText()).isEqualTo(status == 401 ? "Unauthorized" : "Forbidden");
        assertThat(json.path("detail").asText()).isEqualTo(status == 401
                ? "Authentication is required." : "The requested operation is not permitted.");
        assertThat(json.path("code").asText()).isEqualTo(code);
        assertThat(UUID.fromString(json.path("correlationId").asText()).version()).isEqualTo(4);
        assertThat(json.path("instance").asText()).startsWith("urn:uuid:");
        assertThat(UUID.fromString(instance(result).substring("urn:uuid:".length())).version()).isEqualTo(4);
        if (status == 401) {
            assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        }
    }

    private String instance(MvcResult result) throws Exception {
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
                if (!token.equals("accepted-token")) {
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
