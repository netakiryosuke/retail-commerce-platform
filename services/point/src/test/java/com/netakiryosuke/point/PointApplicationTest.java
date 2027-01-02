package com.netakiryosuke.point;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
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
class PointApplicationTest {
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
    @DisplayName("未実装履歴・残高・管理情報は認証ヘッダーを偽装しても公開されない")
    void unpublishedRoutesAreDenied() throws Exception {
        // Given
        List<String> paths = List.of("/actuator/env", "/point-transactions", "/point-accounts/fixture-secret", "/error");
        // When・Then
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String path : paths) {
                for (String authorization : List.of("Bearer forged", "Basic Zm9vOmJhcg==")) {
                    HttpResponse<String> response = client.send(HttpRequest.newBuilder(
                                    URI.create("http://127.0.0.1:" + port + path))
                                    .header("Authorization", authorization).build(), HttpResponse.BodyHandlers.ofString());
                    Assertions.assertThat(response.statusCode()).isEqualTo(401);
                    Assertions.assertThat(response.headers().firstValue("Content-Type"))
                            .hasValueSatisfying(value -> Assertions.assertThat(value).startsWith("application/problem+json"));
                    Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
                    Assertions.assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
                    Assertions.assertThat(response.body()).contains("\"status\":401", "\"code\":\"UNAUTHORIZED\"")
                            .doesNotContain("forged", "fixture-secret", "Zm9vOmJhcg==");
                }
            }
        }
    }
}
