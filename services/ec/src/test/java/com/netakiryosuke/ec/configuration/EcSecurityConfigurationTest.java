package com.netakiryosuke.ec.configuration;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "management.health.db.enabled=false", "server.address=127.0.0.1"})
@Import(EcSecurityConfigurationTest.HealthFaultFixture.class)
class EcSecurityConfigurationTest {
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final String HEALTH = "/actuator/health";
    private static final String SENSITIVE = "fixture-sensitive-value";

    @MockitoBean
    private DataSource dataSource;

    @LocalServerPort
    private int port;

    @Test
    @DisplayName("匿名GET healthのみ許可し未接続の業務APIや管理機能を閉じる")
    void healthOnly() throws Exception {
        // Given
        List<HttpRequest> denied = List.of(request("/checkouts").GET().build(),
                request("/orders").header("Authorization", "Bearer " + SENSITIVE).GET().build(),
                request("/error?message=" + SENSITIVE).GET().build(),
                request(HEALTH).POST(HttpRequest.BodyPublishers.noBody()).build());
        // When
        HttpResponse<String> health;
        HttpResponse<String> hiddenActuator;
        List<HttpResponse<String>> rejectedResponses = new ArrayList<>();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            health = client.send(request(HEALTH).setHeader("Accept", "*/*").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            hiddenActuator = client.send(request("/actuator/env?secret=" + SENSITIVE).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            for (HttpRequest rejectedRequest : denied) {
                rejectedResponses.add(client.send(rejectedRequest, HttpResponse.BodyHandlers.ofString()));
            }
        }
        // Then
        Assertions.assertThat(health.statusCode()).isEqualTo(200);
        Assertions.assertThat(health.body()).isEqualTo("{\"status\":\"UP\"}");
        assertProblem(hiddenActuator, 404, "Not Found", "NOT_FOUND", "The requested resource was not found.");
        Assertions.assertThat(hiddenActuator.headers().firstValue("WWW-Authenticate")).isEmpty();
        Assertions.assertThat(hiddenActuator.body()).doesNotContain("/actuator/env");
        for (HttpResponse<String> rejected : rejectedResponses) {
            assertProblem(rejected, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
            Assertions.assertThat(rejected.headers().firstValue("WWW-Authenticate")).contains("Bearer");
            Assertions.assertThat(rejected.headers().firstValue("Set-Cookie")).isEmpty();
            Assertions.assertThat(rejected.headers().firstValue("Location")).isEmpty();
        }
    }

    @Test
    @DisplayName("許可したhealthで発生したServletエラーは元の503のまま安全なProblem Detailsを返す")
    void errorDispatch() throws Exception {
        // Given
        HttpRequest fault = request(HEALTH).header("X-Fixture-Fault", SENSITIVE).GET().build();
        // When
        HttpResponse<String> failed;
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            failed = client.send(fault, HttpResponse.BodyHandlers.ofString());
        }
        // Then
        assertProblem(failed, 503, "Service Unavailable", "SERVICE_UNAVAILABLE", "A required service is temporarily unavailable.");
        Assertions.assertThat(failed.headers().firstValue("WWW-Authenticate")).isEmpty();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class HealthFaultFixture {
        @Bean
        FilterRegistrationBean<Filter> healthFaultFilter() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((request, response, chain) -> {
                if (Objects.equals(SENSITIVE, ((HttpServletRequest) request).getHeader("X-Fixture-Fault"))) {
                    ((HttpServletResponse) response).sendError(503, SENSITIVE);
                    return;
                }
                chain.doFilter(request, response);
            });
            registration.addUrlPatterns(HEALTH);
            registration.setDispatcherTypes(DispatcherType.REQUEST);
            registration.setOrder(Ordered.LOWEST_PRECEDENCE);
            return registration;
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/problem+json");
    }

    private static void assertProblem(HttpResponse<String> response, int status, String title, String code, String detail) {
        Assertions.assertThat(response.statusCode()).isEqualTo(status);
        Assertions.assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(value ->
                Assertions.assertThat(value).startsWith("application/problem+json"));
        Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode body = JSON_MAPPER.readTree(response.body());
        Assertions.assertThat(body.size()).isEqualTo(7);
        Assertions.assertThat(body.path("type").asString()).isEqualTo("about:blank");
        Assertions.assertThat(body.path("title").asString()).isEqualTo(title);
        Assertions.assertThat(body.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(body.path("detail").asString()).isEqualTo(detail);
        Assertions.assertThat(body.path("code").asString()).isEqualTo(code);
        String instance = body.path("instance").asString();
        UUID instanceId = UUID.fromString(instance.substring("urn:uuid:".length()));
        UUID correlationId = UUID.fromString(body.path("correlationId").asString());
        Assertions.assertThat(instance).isEqualTo("urn:uuid:" + instanceId);
        Assertions.assertThat(instanceId.version()).isEqualTo(4);
        Assertions.assertThat(correlationId).isNotEqualTo(instanceId);
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/checkouts", "/orders", HEALTH);
    }
}
