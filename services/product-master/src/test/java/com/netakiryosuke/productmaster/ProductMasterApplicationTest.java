package com.netakiryosuke.productmaster;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.enabled=false", "server.address=127.0.0.1"})
class ProductMasterApplicationTest {
    @MockitoBean
    private DataSource dataSource;

    @Autowired
    private ApplicationContext applicationContext;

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
    @DisplayName("スタッフ専用Beanなしではブランド検索を公開しない")
    void brandReadsRemainClosedWithoutStaffBeans() throws Exception {
        // Given
        URI uri = URI.create("http://127.0.0.1:" + port + "/brands");

        // When
        HttpResponse<String> response;
        try (HttpClient client = HttpClient.newHttpClient()) {
            response = client.send(HttpRequest.newBuilder(uri).header("Authorization", "Bearer fixture-token").build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        // Then
        Assertions.assertThat(response.statusCode()).isEqualTo(401);
        Assertions.assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        Assertions.assertThat(response.body()).doesNotContain("fixture-token");
    }

    @Test
    @DisplayName("通常のBoot起動では専用試験のdecoder、HTTP fixtureを登録しない")
    void excludesSecurityFixtureBeans() {
        // Given
        List<String> fixtureNames = List.of("genericJwtDecoder", "dedicatedJwtDecoder", "healthController", "genericCalls");

        // When
        List<String> registered = fixtureNames.stream().filter(applicationContext::containsBean).toList();

        // Then
        Assertions.assertThat(registered).isEmpty();
    }
}
