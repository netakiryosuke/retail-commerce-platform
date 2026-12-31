package com.netakiryosuke.member.presentation;

import java.util.Set;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;

class MemberControllerAdviceTest {
    @Test
    @DisplayName("MVC例外のHTTPヘッダーを維持し生例外・元本文・リクエストURIを問題詳細に含めない")
    void preservesFrameworkHeadersAndReplacesUnsafeProblem() {
        // Given
        MemberControllerAdvice advice = new MemberControllerAdvice();
        HttpHeaders headers = new HttpHeaders();
        headers.setAllow(Set.of(HttpMethod.GET, HttpMethod.valueOf("PRIVATE-METHOD")));
        headers.set(HttpHeaders.RETRY_AFTER, "15");
        headers.setContentLength(99);
        headers.set("X-Private-Header", "private-header-value");
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error_description=private-challenge");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/members/private-path");
        request.setQueryString("email=private-query");
        ProblemDetail unsafe = ProblemDetail.forStatusAndDetail(HttpStatus.METHOD_NOT_ALLOWED, "private-detail");
        unsafe.setProperty("rawException", "private-exception");
        // When
        ResponseEntity<Object> response = advice.handleExceptionInternal(
                new IllegalStateException("private-exception"), unsafe, headers, HttpStatus.METHOD_NOT_ALLOWED,
                new ServletWebRequest(request, new MockHttpServletResponse()));
        // Then
        Assertions.assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        Assertions.assertThat(response.getHeaders().getAllow()).containsExactly(HttpMethod.GET);
        Assertions.assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
        Assertions.assertThat(response.getHeaders().getFirst("X-Private-Header")).isNull();
        Assertions.assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isNull();
        Assertions.assertThat(response.getHeaders().getContentLength()).isEqualTo(-1);
        Assertions.assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        Assertions.assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        Assertions.assertThat(response.getBody()).isInstanceOfSatisfying(ProblemDetail.class, problem -> {
            Assertions.assertThat(problem.getTitle()).isEqualTo("Method Not Allowed");
            Assertions.assertThat(problem.getStatus()).isEqualTo(405);
            Assertions.assertThat(problem.getDetail()).isEqualTo("The request could not be processed.");
            Assertions.assertThat(problem.getInstance().toString())
                    .matches("urn:uuid:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
            Assertions.assertThat(problem.getProperties()).containsOnlyKeys("code", "correlationId");
        });
    }
    @Test
    @DisplayName("401では生チャレンジを固定Bearerへ置き換え任意ヘッダーを公開しない")
    void sanitizesAuthenticationChallenge() {
        // Given
        MemberControllerAdvice advice = new MemberControllerAdvice();
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error_description=private-challenge");
        headers.set("X-Private-Header", "private-header-value");
        // When
        ResponseEntity<Object> response = advice.handleExceptionInternal(
                new IllegalStateException("private-exception"), null, headers, HttpStatus.UNAUTHORIZED,
                new ServletWebRequest(new MockHttpServletRequest(), new MockHttpServletResponse()));
        // Then
        Assertions.assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        Assertions.assertThat(response.getHeaders().getFirst("X-Private-Header")).isNull();
    }

    @Test
    @DisplayName("Retry-Afterは該当statusのみ安全な秒数またはHTTP日付を維持する")
    void preservesOnlyValidRetryAfter() {
        // Given
        MemberControllerAdvice advice = new MemberControllerAdvice();
        HttpHeaders seconds = new HttpHeaders();
        seconds.set(HttpHeaders.RETRY_AFTER, "15");
        HttpHeaders date = new HttpHeaders();
        date.set(HttpHeaders.RETRY_AFTER, "Wed, 21 Oct 2015 07:28:00 GMT");
        HttpHeaders invalid = new HttpHeaders();
        invalid.set(HttpHeaders.RETRY_AFTER, "private-retry-value");
        IllegalStateException failure = new IllegalStateException("private-exception");
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest(), new MockHttpServletResponse());
        // When
        ResponseEntity<Object> limited = advice.handleExceptionInternal(
                failure, null, seconds, HttpStatus.TOO_MANY_REQUESTS, request);
        ResponseEntity<Object> unavailable = advice.handleExceptionInternal(
                failure, null, date, HttpStatus.SERVICE_UNAVAILABLE, request);
        ResponseEntity<Object> malformed = advice.handleExceptionInternal(
                failure, null, invalid, HttpStatus.SERVICE_UNAVAILABLE, request);
        // Then
        Assertions.assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("15");
        Assertions.assertThat(unavailable.getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("Wed, 21 Oct 2015 07:28:00 GMT");
        Assertions.assertThat(malformed.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
    }
}
