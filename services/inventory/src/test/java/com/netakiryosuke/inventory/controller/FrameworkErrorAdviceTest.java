package com.netakiryosuke.inventory.controller;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;

class FrameworkErrorAdviceTest {
    @Test
    @DisplayName("未処理例外は生メッセージを含めず安全な500に変換する")
    void unexpectedExceptionIsRedacted() {
        // Given
        FrameworkErrorAdvice advice = new FrameworkErrorAdvice();
        RuntimeException failure = new IllegalStateException("fixture-secret");
        // When
        ResponseEntity<ProblemDetail> response = advice.handle(failure);
        // Then
        Assertions.assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        Assertions.assertThat(response.getBody()).isNotNull();
        Assertions.assertThat(response.getBody().getDetail()).isEqualTo("The request could not be completed.");
        Assertions.assertThat(response.getBody().toString()).doesNotContain("fixture-secret");
    }

    @Test
    @DisplayName("401は固定Bearer challengeのみを返し、任意のエラー詳細・ヘッダーを反射しない")
    void unauthorizedChallengeIsFixed() {
        // Given
        FrameworkErrorAdvice advice = new FrameworkErrorAdvice();
        ErrorResponseException failure = new ErrorResponseException(HttpStatus.UNAUTHORIZED,
                ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "fixture-secret"), null);
        failure.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error_description=\"fixture-secret\"");
        failure.getHeaders().set("X-Internal-Detail", "fixture-secret");
        // When
        ResponseEntity<ProblemDetail> response = advice.handle(failure);
        // Then
        Assertions.assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        Assertions.assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        Assertions.assertThat(response.getHeaders().getFirst("X-Internal-Detail")).isNull();
        Assertions.assertThat(response.getBody()).isNotNull();
        Assertions.assertThat(response.getBody().toString()).doesNotContain("fixture-secret");
    }
}
