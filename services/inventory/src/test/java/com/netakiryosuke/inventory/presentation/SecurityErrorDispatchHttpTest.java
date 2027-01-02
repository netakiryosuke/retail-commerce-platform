package com.netakiryosuke.inventory.presentation;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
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
        properties = {"spring.flyway.enabled=false", "management.health.db.enabled=false",
                "server.address=127.0.0.1"})
@Import(SecurityErrorDispatchHttpTest.ErrorDispatchFixture.class)
class SecurityErrorDispatchHttpTest {
    private static final String HEALTH = "/actuator/health";
    private static final String FAULT_HEADER = "X-Inventory-Error-Fixture";
    private static final String SENSITIVE = "fixture-sensitive-value";
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    @MockitoBean
    private DataSource dataSource;

    @Autowired
    private ErrorDispatchProbe probe;

    @LocalServerPort
    private int port;

    @Test
    @Timeout(30)
    @DisplayName("本番認可後の既存healthで発生したServlet 503をERROR dispatchが維持し直接error要求は拒否する")
    void preservesServletErrorAfterSecurityWithoutOpeningDirectErrorPath() throws Exception {
        // Given
        HttpRequest normal = request(HEALTH).setHeader("Accept", "*/*").GET().build();
        HttpRequest direct = request("/error?message=" + SENSITIVE).GET().build();
        HttpRequest fault = request(HEALTH).header(FAULT_HEADER, SENSITIVE).GET().build();
        // When
        HttpResponse<String> healthy;
        HttpResponse<String> denied;
        HttpResponse<String> failed;
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            healthy = client.send(normal, HttpResponse.BodyHandlers.ofString());
            denied = client.send(direct, HttpResponse.BodyHandlers.ofString());
            failed = client.send(fault, HttpResponse.BodyHandlers.ofString());
        }
        // Then
        Assertions.assertThat(healthy.statusCode()).isEqualTo(200);
        assertProblem(denied, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
        Assertions.assertThat(denied.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        Assertions.assertThat(probe.faultCalls.get()).isEqualTo(1);
        Assertions.assertThat(probe.errorDispatchCalls.get()).isEqualTo(1);
        Assertions.assertThat(probe.originatingStatus.get()).isEqualTo(503);
        Assertions.assertThat(failed.statusCode())
                .as("本番認可後に発生した元の503をERROR dispatchでも維持する").isEqualTo(503);
        assertProblem(failed, 503, "Service Unavailable", "SERVICE_UNAVAILABLE",
                "A required service is temporarily unavailable.");
        Assertions.assertThat(failed.headers().firstValue("WWW-Authenticate")).isEmpty();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ErrorDispatchFixture {
        @Bean
        ErrorDispatchProbe errorDispatchProbe() {
            return new ErrorDispatchProbe();
        }

        @Bean
        FilterRegistrationBean<Filter> healthFaultFilter(ErrorDispatchProbe probe) {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((request, response, chain) -> {
                HttpServletRequest httpRequest = (HttpServletRequest) request;
                if ("GET".equals(httpRequest.getMethod()) && SENSITIVE.equals(httpRequest.getHeader(FAULT_HEADER))) {
                    probe.faultCalls.incrementAndGet();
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

        @Bean
        FilterRegistrationBean<Filter> errorDispatchObserver(ErrorDispatchProbe probe) {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((request, response, chain) -> {
                probe.errorDispatchCalls.incrementAndGet();
                probe.originatingStatus.set(request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE));
                chain.doFilter(request, response);
            });
            registration.addUrlPatterns("/error");
            registration.setDispatcherTypes(DispatcherType.ERROR);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }

    private static final class ErrorDispatchProbe {
        private final AtomicInteger faultCalls = new AtomicInteger();
        private final AtomicInteger errorDispatchCalls = new AtomicInteger();
        private final AtomicReference<Object> originatingStatus = new AtomicReference<>();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/problem+json");
    }

    private static void assertProblem(HttpResponse<String> response, int status, String title, String code, String detail)
            throws Exception {
        Assertions.assertThat(response.statusCode()).isEqualTo(status);
        Assertions.assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(value ->
                Assertions.assertThat(value).startsWith("application/problem+json"));
        Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode body = JSON_MAPPER.readTree(response.body());
        Assertions.assertThat(body.size()).isEqualTo(7);
        Assertions.assertThat(body.path("type").asString()).isEqualTo("about:blank");
        Assertions.assertThat(body.path("title").asString()).isEqualTo(title);
        Assertions.assertThat(body.path("status").isIntegralNumber()).isTrue();
        Assertions.assertThat(body.path("status").asInt()).isEqualTo(status);
        Assertions.assertThat(body.path("detail").asString()).isEqualTo(detail);
        Assertions.assertThat(body.path("code").asString()).isEqualTo(code);
        String instance = body.path("instance").asString();
        Assertions.assertThat(instance).startsWith("urn:uuid:");
        UUID instanceId = UUID.fromString(instance.substring("urn:uuid:".length()));
        UUID correlationId = UUID.fromString(body.path("correlationId").asString());
        Assertions.assertThat(instance).isEqualTo("urn:uuid:" + instanceId);
        Assertions.assertThat(instanceId.version()).isEqualTo(4);
        Assertions.assertThat(instanceId.variant()).isEqualTo(2);
        Assertions.assertThat(correlationId.version()).isEqualTo(4);
        Assertions.assertThat(correlationId.variant()).isEqualTo(2);
        Assertions.assertThat(correlationId).isNotEqualTo(instanceId);
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/error", HEALTH);
    }
}
