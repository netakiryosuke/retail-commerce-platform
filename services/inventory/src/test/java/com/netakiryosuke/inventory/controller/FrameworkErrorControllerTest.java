package com.netakiryosuke.inventory.controller;

import jakarta.servlet.RequestDispatcher;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

class FrameworkErrorControllerTest {
    @Test
    @DisplayName("Servletエラーのstatusを保ち生の例外・URLはProblem Detailsに渡さない")
    void errorDispatchPreservesStatusWithoutInput() {
        // Given
        FrameworkErrorController controller = new FrameworkErrorController();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 503);
        request.setAttribute(RequestDispatcher.ERROR_MESSAGE, "fixture-secret");
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/fixture-secret");
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("fixture-secret"));
        // When
        ResponseEntity<ProblemDetail> response = controller.error(request);
        // Then
        Assertions.assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        Assertions.assertThat(response.getBody()).isNotNull();
        Assertions.assertThat(response.getBody().getStatus()).isEqualTo(503);
        Assertions.assertThat(response.getBody().getDetail()).isEqualTo("A required service is temporarily unavailable.");
        Assertions.assertThat(response.getBody().getInstance().toString()).startsWith("urn:uuid:");
        Assertions.assertThat(response.getBody().toString()).doesNotContain("fixture-secret");
    }

    @Test
    @DisplayName("不正または成功statusのエラーdispatchを500として拒否する")
    void invalidStatusFailsClosed() {
        // Given
        FrameworkErrorController controller = new FrameworkErrorController();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 200);
        // When
        ResponseEntity<ProblemDetail> response = controller.error(request);
        // Then
        Assertions.assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        Assertions.assertThat(response.getBody()).isNotNull();
        Assertions.assertThat(response.getBody().getStatus()).isEqualTo(500);
    }
}
