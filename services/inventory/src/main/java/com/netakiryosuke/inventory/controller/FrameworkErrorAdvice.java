package com.netakiryosuke.inventory.controller;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
class FrameworkErrorAdvice {
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handle(Exception exception) {
        if (exception instanceof ErrorResponse framework) {
            return FrameworkProblemDetails.response(framework.getStatusCode(), framework.getHeaders());
        }
        return FrameworkProblemDetails.response(HttpStatus.INTERNAL_SERVER_ERROR, HttpHeaders.EMPTY);
    }
}
