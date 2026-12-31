package com.netakiryosuke.member.controller;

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
        headers.setAllow(Set.of(HttpMethod.GET));
        headers.set(HttpHeaders.RETRY_AFTER, "15");
        headers.setContentLength(99);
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
        Assertions.assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("15");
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
}
