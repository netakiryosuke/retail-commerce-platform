package com.netakiryosuke.mockpsp.presentation;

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
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.error.ErrorPage;
import org.springframework.boot.web.error.ErrorPageRegistrar;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "management.health.db.enabled=false",
                "server.address=127.0.0.1"})
@Import(SecurityErrorDispatchHttpTest.ErrorDispatchFixture.class)
class SecurityErrorDispatchHttpTest {
    private static final String HEALTH = "/actuator/health";
    private static final String AUTHORIZATIONS = "/authorizations";
    private static final String OTHER_ERROR = "/error/other";
    private static final String FAULT_HEADER = "X-Psp-Error-Fixture";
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
    @DisplayName("本番認可後の503を厳密なerror再dispatchで維持し、直接error・別ERROR経路・未認可APIを拒否する")
    void preservesServletErrorAfterSecurityWithoutOpeningDirectErrorPath() throws Exception {
        // Given
        HttpRequest normal = request(HEALTH).setHeader("Accept", "*/*").GET().build();
        HttpRequest direct = request("/error?message=" + SENSITIVE).GET().build();
        HttpRequest fault = request(HEALTH).header(FAULT_HEADER, SENSITIVE).GET().build();
        HttpRequest alternateFault = request(HEALTH).header(FAULT_HEADER, SENSITIVE + "-other").GET().build();
        HttpRequest healthErrorFault = request(HEALTH).header(FAULT_HEADER, SENSITIVE + "-health").GET().build();
        HttpRequest deniedBusiness = request(AUTHORIZATIONS).header(FAULT_HEADER, SENSITIVE).GET().build();
        HttpRequest deniedHealthPost = request(HEALTH).POST(HttpRequest.BodyPublishers.noBody()).build();
        // When
        HttpResponse<String> healthy;
        HttpResponse<String> denied;
        HttpResponse<String> failed;
        HttpResponse<String> deniedAlternateError;
        HttpResponse<String> deniedHealthError;
        HttpResponse<String> business;
        HttpResponse<String> postHealth;
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            healthy = client.send(normal, HttpResponse.BodyHandlers.ofString());
            denied = client.send(direct, HttpResponse.BodyHandlers.ofString());
            failed = client.send(fault, HttpResponse.BodyHandlers.ofString());
            deniedAlternateError = client.send(alternateFault, HttpResponse.BodyHandlers.ofString());
            deniedHealthError = client.send(healthErrorFault, HttpResponse.BodyHandlers.ofString());
            business = client.send(deniedBusiness, HttpResponse.BodyHandlers.ofString());
            postHealth = client.send(deniedHealthPost, HttpResponse.BodyHandlers.ofString());
        }
        // Then
        Assertions.assertThat(healthy.statusCode()).isEqualTo(200);
        assertProblem(denied, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
        Assertions.assertThat(denied.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        Assertions.assertThat(probe.faultCalls.get()).isEqualTo(3);
        Assertions.assertThat(probe.errorDispatches).containsExactly(
                new ErrorDispatch("/error", 503),
                new ErrorDispatch(OTHER_ERROR, 502),
                new ErrorDispatch(HEALTH, 504));
        for (HttpResponse<String> rejected : List.of(deniedAlternateError, deniedHealthError, business, postHealth)) {
            assertProblem(rejected, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
            Assertions.assertThat(rejected.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        }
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
        ErrorPageRegistrar alternateErrorPages() {
            return registry -> registry.addErrorPages(
                    new ErrorPage(HttpStatus.BAD_GATEWAY, OTHER_ERROR),
                    new ErrorPage(HttpStatus.GATEWAY_TIMEOUT, HEALTH));
        }

        @Bean
        FilterRegistrationBean<Filter> healthFaultFilter(ErrorDispatchProbe probe) {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((request, response, chain) -> {
                HttpServletRequest httpRequest = (HttpServletRequest) request;
                String fault = httpRequest.getHeader(FAULT_HEADER);
                if (Objects.equals("GET", httpRequest.getMethod()) && fault != null
                        && List.of(SENSITIVE, SENSITIVE + "-other", SENSITIVE + "-health").contains(fault)) {
                    int status = switch (fault) {
                        case SENSITIVE -> 503;
                        case SENSITIVE + "-other" -> 502;
                        case SENSITIVE + "-health" -> 504;
                        default -> throw new IllegalStateException("Unexpected fixture fault");
                    };
                    probe.faultCalls.incrementAndGet();
                    ((HttpServletResponse) response).sendError(status, SENSITIVE);
                    return;
                }
                chain.doFilter(request, response);
            });
            registration.addUrlPatterns(HEALTH, AUTHORIZATIONS);
            registration.setDispatcherTypes(DispatcherType.REQUEST);
            registration.setOrder(Ordered.LOWEST_PRECEDENCE);
            return registration;
        }

        @Bean
        FilterRegistrationBean<Filter> errorDispatchObserver(ErrorDispatchProbe probe) {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((request, response, chain) -> {
                HttpServletRequest httpRequest = (HttpServletRequest) request;
                probe.errorDispatches.add(new ErrorDispatch(httpRequest.getRequestURI(),
                        request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE)));
                chain.doFilter(request, response);
            });
            registration.addUrlPatterns("/*");
            registration.setDispatcherTypes(DispatcherType.ERROR);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }

    private static final class ErrorDispatchProbe {
        private final AtomicInteger faultCalls = new AtomicInteger();
        private final ConcurrentLinkedQueue<ErrorDispatch> errorDispatches = new ConcurrentLinkedQueue<>();
    }

    private record ErrorDispatch(String path, Object originatingStatus) {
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
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/error", HEALTH, AUTHORIZATIONS);
    }
}
