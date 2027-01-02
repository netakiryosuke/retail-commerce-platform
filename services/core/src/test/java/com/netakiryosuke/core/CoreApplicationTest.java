package com.netakiryosuke.core;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
class CoreApplicationTest {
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
    @DisplayName("本番認証設定はhealth以外の未認証アクセスを安全に拒否する")
    void rejectsUnconfiguredHttpAccess() throws Exception {
        // Given
        String base = "http://127.0.0.1:" + port;
        List<String> paths = List.of("/", "/actuator/env", "/error", "/sales-documents");
        List<HttpResponse<String>> responses = new ArrayList<>();
        // When
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String path : paths) {
                responses.add(client.send(HttpRequest.newBuilder(URI.create(base + path)).build(),
                        HttpResponse.BodyHandlers.ofString()));
            }
        }
        // Then
        for (int index = 0; index < paths.size(); index++) {
            HttpResponse<String> response = responses.get(index);
            String path = paths.get(index);
            Assertions.assertThat(response.statusCode()).isEqualTo(401);
            Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
            Assertions.assertThat(response.headers().firstValue("Content-Type"))
                    .hasValueSatisfying(value -> Assertions.assertThat(value).startsWith("application/problem+json"));
            Assertions.assertThat(response.body()).doesNotContain(Objects.equals(path, "/") ? "/actuator" : path);
        }
    }
}
