package com.netakiryosuke.inventory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "server.address=127.0.0.1"})
class InventoryApplicationTest {
    @MockitoBean
    private DataSource dataSource;

    @LocalServerPort
    private int port;

    @Test
    @DisplayName("DB接続失敗時は内部情報を含めずに503を返す")
    void databaseUnavailable() throws Exception {
        // Given
        Mockito.when(dataSource.getConnection()).thenThrow(new SQLException("接続失敗"));
        URI health = URI.create("http://127.0.0.1:" + port + "/actuator/health");
        // When
        HttpResponse<String> response;
        try (HttpClient client = HttpClient.newHttpClient()) {
            response = client.send(HttpRequest.newBuilder(health).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
        // Then
        Assertions.assertThat(response.statusCode()).isEqualTo(503);
        Assertions.assertThat(response.body()).isEqualTo("{\"status\":\"DOWN\"}");
    }

    @Test
    @DisplayName("実HTTPでは公開health以外のフレームワーク経路も認証境界で拒否する")
    void deniesAnonymousFrameworkPaths() throws Exception {
        // Given
        Mockito.clearInvocations(dataSource);
        String base = "http://127.0.0.1:" + port;
        List<HttpRequest> requests = List.of(
                HttpRequest.newBuilder(URI.create(base + "/unmapped/fixture")).build(),
                HttpRequest.newBuilder(URI.create(base + "/actuator/env")).build(),
                HttpRequest.newBuilder(URI.create(base + "/error")).build(),
                HttpRequest.newBuilder(URI.create(base + "/actuator/health"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build());
        // When
        List<HttpResponse<String>> responses = new ArrayList<>();
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (HttpRequest request : requests) {
                responses.add(client.send(request, HttpResponse.BodyHandlers.ofString()));
            }
        }
        // Then
        Assertions.assertThat(responses).allSatisfy(response -> {
            Assertions.assertThat(response.statusCode()).isEqualTo(401);
            Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
            Assertions.assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            Assertions.assertThat(response.body()).contains("UNAUTHORIZED")
                    .doesNotContain("/unmapped/", "/actuator/", "/error");
        });
        Mockito.verifyNoInteractions(dataSource);
    }

    @Test
    @DisplayName("既定無効のM2M認証は業務DBに到達せず安全な401を返す")
    void rejectsBusinessRequestsBeforeDatabase() throws Exception {
        // Given
        Mockito.clearInvocations(dataSource);
        URI inventories = URI.create("http://127.0.0.1:" + port + "/inventories");
        // When
        HttpResponse<String> anonymous;
        HttpResponse<String> bearer;
        try (HttpClient client = HttpClient.newHttpClient()) {
            anonymous = client.send(HttpRequest.newBuilder(inventories).build(), HttpResponse.BodyHandlers.ofString());
            bearer = client.send(HttpRequest.newBuilder(inventories).header("Authorization", "Bearer fixture-token").build(),
                    HttpResponse.BodyHandlers.ofString());
        }
        // Then
        Assertions.assertThat(anonymous.statusCode()).isEqualTo(401);
        Assertions.assertThat(bearer.statusCode()).isEqualTo(401);
        Assertions.assertThat(bearer.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        Assertions.assertThat(bearer.headers().firstValue("Cache-Control")).contains("no-store");
        Assertions.assertThat(bearer.body()).contains("UNAUTHORIZED").doesNotContain("fixture-token");
        Mockito.verifyNoInteractions(dataSource);
    }
}
