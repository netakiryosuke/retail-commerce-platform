package com.netakiryosuke.point.presentation;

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
import java.util.concurrent.ConcurrentLinkedQueue;
import org.springframework.beans.factory.annotation.Autowired;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.error.ErrorPage;
import org.springframework.boot.web.error.ErrorPageRegistrar;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "server.address=127.0.0.1"})
@Import(FrameworkErrorHttpTest.ServletErrorFixture.class)
class FrameworkErrorHttpTest {
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final String SENSITIVE = "fixture-sensitive-value";

    @MockitoBean
    private DataSource dataSource;

    @Autowired
    private ErrorDispatchProbe probe;

    @LocalServerPort
    private int port;

    @Test
    @DisplayName("未定義URLは本番認可で401 Problem Detailsとなり、URL・相関入力を含めない")
    void unknownPathReturnsSafeProblem() throws Exception {
        // Given
        String path = "/unmapped/" + SENSITIVE + "?secret=" + SENSITIVE;
        // When
        HttpResponse<String> first = get(path, "application/json");
        HttpResponse<String> second = get(path, "text/html");
        // Then
        JsonNode firstBody = assertUnauthorized(first);
        JsonNode secondBody = assertUnauthorized(second);
        Assertions.assertThat(firstBody.path("instance").asString()).isNotEqualTo(secondBody.path("instance").asString());
        Assertions.assertThat(firstBody.path("correlationId").asString())
                .isNotEqualTo(secondBody.path("correlationId").asString());
        Assertions.assertThat(first.body()).doesNotContain(SENSITIVE);
        Assertions.assertThat(second.body()).doesNotContain(SENSITIVE);
    }

    @Test
    @DisplayName("非公開Actuator機能は401となり、管理情報を出さない")
    void hiddenActuatorIsDenied() throws Exception {
        // Given
        String path = "/actuator/env?secret=" + SENSITIVE;
        // When
        HttpResponse<String> response = get(path, "application/problem+json");
        // Then
        assertUnauthorized(response);
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/actuator/env");
    }

    @Test
    @DisplayName("healthのGET以外は本番認可で401となり、Allowを返さない")
    void unsupportedHealthMethodIsDenied() throws Exception {
        // Given
        HttpRequest request = HttpRequest.newBuilder(uri("/actuator/health"))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/problem+json")
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        // When
        HttpResponse<String> response = send(request);
        // Then
        assertUnauthorized(response);
        Assertions.assertThat(response.headers().firstValue("Allow")).isEmpty();
        Assertions.assertThat(response.body()).doesNotContain("/actuator/health");
    }

    @Test
    @DisplayName("直接Servlet error pathへのREQUESTは401となり入力を反射しない")
    void directErrorPathIsDenied() throws Exception {
        // Given
        String path = "/error?message=" + SENSITIVE + "&trace=true";
        // When
        HttpResponse<String> response = get(path, "text/html");
        // Then
        assertUnauthorized(response);
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/error", "trace");
    }

    @Test
    @DisplayName("MVC外のFilterが送出した実ERRORは正規/errorのみ503を維持し、別経路とhealthへのdispatchは拒否する")
    void servletFilterErrorDispatchReturnsSafeProblem() throws Exception {
        // Given
        String path = "/fixture-servlet-error?secret=" + SENSITIVE;
        probe.errorDispatches.clear();
        // When
        HttpResponse<String> response = get(path, "text/html");
        HttpResponse<String> otherError = get(path + "&fixture=other", "text/html");
        HttpResponse<String> healthError = get(path + "&fixture=health", "text/html");
        // Then
        assertProblem(response, 503, "Service Unavailable", "SERVICE_UNAVAILABLE", "A required service is temporarily unavailable.");
        Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/fixture-servlet-error");
        assertUnauthorized(otherError);
        assertUnauthorized(healthError);
        Assertions.assertThat(otherError.body()).doesNotContain("/error/other");
        Assertions.assertThat(healthError.body()).doesNotContain("/actuator/health");
        Assertions.assertThat(probe.errorDispatches).containsExactly(
                new ErrorDispatch("/error", 503),
                new ErrorDispatch("/error/other", 502),
                new ErrorDispatch("/actuator/health", 504));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ServletErrorFixture {
        @Bean
        ErrorDispatchProbe errorDispatchProbe() {
            return new ErrorDispatchProbe();
        }

        @Bean
        ErrorPageRegistrar alternateErrorPages() {
            return registry -> registry.addErrorPages(
                    new ErrorPage(HttpStatus.BAD_GATEWAY, "/error/other"),
                    new ErrorPage(HttpStatus.GATEWAY_TIMEOUT, "/actuator/health"));
        }

        @Bean
        FilterRegistrationBean<Filter> servletErrorFilter() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((request, response, chain) -> {
                String fixture = request.getParameter("fixture");
                int status = switch (fixture) {
                    case "other" -> 502;
                    case "health" -> 504;
                    case null, default -> 503;
                };
                ((HttpServletResponse) response).sendError(status, SENSITIVE);
            });
            registration.addUrlPatterns("/fixture-servlet-error");
            registration.setDispatcherTypes(DispatcherType.REQUEST);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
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
        private final ConcurrentLinkedQueue<ErrorDispatch> errorDispatches = new ConcurrentLinkedQueue<>();
    }

    private record ErrorDispatch(String path, Object originatingStatus) {
    }

    private JsonNode assertUnauthorized(HttpResponse<String> response) throws Exception {
        JsonNode body = assertProblem(response, 401, "Unauthorized", "UNAUTHORIZED", "Authentication is required.");
        Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        Assertions.assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE);
        return body;
    }

    private HttpResponse<String> get(String path, String accept) throws Exception {
        return send(HttpRequest.newBuilder(uri(path))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", accept)
                .header("X-Correlation-Id", SENSITIVE).build());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private JsonNode assertProblem(HttpResponse<String> response, int status, String title, String code, String detail)
            throws Exception {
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
        Assertions.assertThat(instance).startsWith("urn:uuid:");
        UUID instanceId = UUID.fromString(instance.substring("urn:uuid:".length()));
        Assertions.assertThat(instance).isEqualTo("urn:uuid:" + instanceId);
        Assertions.assertThat(instanceId.version()).isEqualTo(4);
        Assertions.assertThat(instanceId.variant()).isEqualTo(2);
        String correlation = body.path("correlationId").asString();
        UUID correlationId = UUID.fromString(correlation);
        Assertions.assertThat(correlation).isEqualTo(correlationId.toString());
        Assertions.assertThat(correlationId.version()).isEqualTo(4);
        Assertions.assertThat(correlationId.variant()).isEqualTo(2);
        Assertions.assertThat(correlationId).isNotEqualTo(instanceId);
        return body;
    }
}
