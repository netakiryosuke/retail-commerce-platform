package com.netakiryosuke.inventory.presentation;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

class FrameworkProblemDetailsTest {
    @Test
    @DisplayName("405は標準HTTP methodだけをAllowに保持する")
    void allowIsLimitedToStandardMethods() {
        // Given
        HttpHeaders source = new HttpHeaders();
        source.set(HttpHeaders.ALLOW, "GET, PATCH, FIXTURE-SECRET");
        source.set("X-Internal-Detail", "fixture-secret");
        // When
        ResponseEntity<ProblemDetail> response = FrameworkProblemDetails.response(HttpStatus.METHOD_NOT_ALLOWED, source);
        // Then
        Assertions.assertThat(response.getHeaders().getAllow()).containsExactlyInAnyOrder(HttpMethod.GET, HttpMethod.PATCH);
        Assertions.assertThat(response.getHeaders().getFirst("X-Internal-Detail")).isNull();
    }

    @Test
    @DisplayName("415は契約で認めたメディア型のみ保持し、任意パラメータを削除する")
    void supportedMediaTypeParametersAreRemoved() {
        // Given
        HttpHeaders source = new HttpHeaders();
        source.set(HttpHeaders.ACCEPT, "application/json;secret=fixture-secret, application/fixture-secret");
        source.set(HttpHeaders.ACCEPT_PATCH, "application/merge-patch+json;secret=fixture-secret");
        // When
        ResponseEntity<ProblemDetail> response = FrameworkProblemDetails.response(HttpStatus.UNSUPPORTED_MEDIA_TYPE, source);
        // Then
        Assertions.assertThat(response.getHeaders().getAccept()).containsExactly(MediaType.APPLICATION_JSON);
        Assertions.assertThat(response.getHeaders().getAcceptPatch())
                .containsExactly(MediaType.parseMediaType("application/merge-patch+json"));
        Assertions.assertThat(response.getHeaders().toString()).doesNotContain("fixture-secret");
    }

    @Test
    @DisplayName("Retry-Afterは指定statusと安全な秒数または正規のHTTP日時の場合だけ保持する")
    void retryAfterIsValidatedAndRestrictedByStatus() {
        // Given
        HttpHeaders seconds = new HttpHeaders();
        seconds.set(HttpHeaders.RETRY_AFTER, "120");
        HttpHeaders date = new HttpHeaders();
        date.set(HttpHeaders.RETRY_AFTER, "Fri, 01 Jan 2027 00:00:00 GMT");
        HttpHeaders invalid = new HttpHeaders();
        invalid.set(HttpHeaders.RETRY_AFTER, "Thu, 01 Jan 2027 00:00:00 GMT");
        HttpHeaders arbitrary = new HttpHeaders();
        arbitrary.set(HttpHeaders.RETRY_AFTER, "fixture-secret");
        // When
        ResponseEntity<ProblemDetail> payloadTooLarge = FrameworkProblemDetails.response(HttpStatusCode.valueOf(413), seconds);
        ResponseEntity<ProblemDetail> rateLimited = FrameworkProblemDetails.response(HttpStatus.TOO_MANY_REQUESTS, date);
        ResponseEntity<ProblemDetail> unavailable = FrameworkProblemDetails.response(HttpStatus.SERVICE_UNAVAILABLE, seconds);
        ResponseEntity<ProblemDetail> wrongDay = FrameworkProblemDetails.response(HttpStatus.SERVICE_UNAVAILABLE, invalid);
        ResponseEntity<ProblemDetail> arbitraryValue = FrameworkProblemDetails.response(HttpStatus.SERVICE_UNAVAILABLE, arbitrary);
        ResponseEntity<ProblemDetail> wrongStatus = FrameworkProblemDetails.response(HttpStatus.NOT_FOUND, seconds);
        // Then
        Assertions.assertThat(payloadTooLarge.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("120");
        Assertions.assertThat(rateLimited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("Fri, 01 Jan 2027 00:00:00 GMT");
        Assertions.assertThat(unavailable.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("120");
        Assertions.assertThat(wrongDay.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
        Assertions.assertThat(arbitraryValue.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
        Assertions.assertThat(wrongStatus.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
    }
}
