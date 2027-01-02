package com.netakiryosuke.ec.presentation;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.boot.test.web.server.LocalServerPort;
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

    @LocalServerPort
    private int port;

    @Test
    @DisplayName("認可後の未定義URLは404 Problem Detailsを返し、URL・相関入力を含めない")
    void unknownPathReturnsSafeProblem() throws Exception {
        // Given
        String path = "/unmapped/" + SENSITIVE + "?secret=" + SENSITIVE;
        // When
        HttpResponse<String> first = get(path, "application/json");
        HttpResponse<String> second = get(path, "text/html");
        // Then
        JsonNode firstBody = assertProblem(first, 404, "Not Found", "NOT_FOUND", "The requested resource was not found.");
        JsonNode secondBody = assertProblem(second, 404, "Not Found", "NOT_FOUND", "The requested resource was not found.");
        Assertions.assertThat(firstBody.path("instance").asString()).isNotEqualTo(secondBody.path("instance").asString());
        Assertions.assertThat(firstBody.path("correlationId").asString())
                .isNotEqualTo(secondBody.path("correlationId").asString());
        Assertions.assertThat(first.body()).doesNotContain(SENSITIVE);
        Assertions.assertThat(second.body()).doesNotContain(SENSITIVE);
    }

    @Test
    @DisplayName("MVCへ到達した非公開Actuator機能は404となり、管理情報を出さない")
    void hiddenActuatorRemainsNotFound() throws Exception {
        // Given
        String path = "/actuator/env?secret=" + SENSITIVE;
        // When
        HttpResponse<String> response = get(path, "application/problem+json");
        // Then
        assertProblem(response, 404, "Not Found", "NOT_FOUND", "The requested resource was not found.");
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/actuator/env");
    }

    @Test
    @DisplayName("MVCへ到達したhealthの非対応HTTP methodは405とAllowを維持する")
    void unsupportedHealthMethodPreservesAllow() throws Exception {
        // Given
        HttpRequest request = HttpRequest.newBuilder(uri("/actuator/health"))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/problem+json")
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        // When
        HttpResponse<String> response = send(request);
        // Then
        assertProblem(response, 405, "Method Not Allowed", "METHOD_NOT_ALLOWED", "The request method is not allowed.");
        Assertions.assertThat(response.headers().firstValue("Allow")).hasValueSatisfying(value ->
                Assertions.assertThat(value).contains("GET"));
        Assertions.assertThat(response.body()).doesNotContain("/actuator/health");
    }

    @Test
    @DisplayName("Servlet error controllerは未指定statusでも安全な500を返し入力を反射しない")
    void existingErrorPathReturnsSafeFallback() throws Exception {
        // Given
        String path = "/error?message=" + SENSITIVE + "&trace=true";
        // When
        HttpResponse<String> response = get(path, "text/html");
        // Then
        assertProblem(response, 500, "Internal Server Error", "INTERNAL_SERVER_ERROR", "The request could not be completed.");
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/error", "trace");
    }

    @Test
    @DisplayName("MVC外のFilterが送出したServletエラーは実ERROR dispatchで安全な503になる")
    void servletFilterErrorDispatchReturnsSafeProblem() throws Exception {
        // Given
        String path = "/fixture-servlet-error?secret=" + SENSITIVE;
        // When
        HttpResponse<String> response = get(path, "text/html");
        // Then
        assertProblem(response, 503, "Service Unavailable", "SERVICE_UNAVAILABLE", "A required service is temporarily unavailable.");
        Assertions.assertThat(response.body()).doesNotContain(SENSITIVE, "/fixture-servlet-error");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ServletErrorFixture {
        @Bean
        @Order(0)
        SecurityFilterChain frameworkOnlySecurityFilterChain(HttpSecurity http) throws Exception {
            return http.securityMatcher(request -> request.getDispatcherType() == DispatcherType.REQUEST
                            && List.of("/unmapped/" + SENSITIVE, "/actuator/env", "/actuator/health",
                                    "/error", "/fixture-servlet-error").contains(request.getServletPath()))
                    .csrf(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .build();
        }

        @Bean
        FilterRegistrationBean<Filter> servletErrorFilter() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
            registration.setFilter((request, response, chain) ->
                    ((HttpServletResponse) response).sendError(503, SENSITIVE));
            registration.addUrlPatterns("/fixture-servlet-error");
            registration.setDispatcherTypes(DispatcherType.REQUEST);
            return registration;
        }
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
        Assertions.assertThat(correlationId).isNotEqualTo(instanceId);
        return body;
    }
}
