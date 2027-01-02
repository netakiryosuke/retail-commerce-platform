package com.netakiryosuke.mockpsp.presentation;

import com.netakiryosuke.mockpsp.application.exception.PaymentMethodNotFoundException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(PaymentMethodNotFoundException.class)
    public ResponseEntity<ProblemDetail> notFound() {
        return FrameworkProblemDetails.response(HttpStatus.NOT_FOUND, HttpHeaders.EMPTY);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> forbidden() {
        return FrameworkProblemDetails.response(HttpStatus.FORBIDDEN, HttpHeaders.EMPTY);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<ProblemDetail> unavailable() {
        return FrameworkProblemDetails.response(HttpStatus.SERVICE_UNAVAILABLE, HttpHeaders.EMPTY);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handle(Exception exception) {
        if (exception instanceof ErrorResponse framework) {
            return FrameworkProblemDetails.response(framework.getStatusCode(), framework.getHeaders());
        }
        return FrameworkProblemDetails.response(HttpStatus.INTERNAL_SERVER_ERROR, HttpHeaders.EMPTY);
    }
}
