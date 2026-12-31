package com.netakiryosuke.member.controller;

import com.netakiryosuke.member.application.service.MemberNotFoundException;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
class MemberControllerAdvice extends ResponseEntityExceptionHandler {
    @ExceptionHandler(MemberNotFoundException.class)
    ResponseEntity<ProblemDetail> notFound() {
        return error(HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetail> forbidden() {
        return error(HttpStatus.FORBIDDEN);
    }

    @ExceptionHandler({IdentityUnavailableException.class, DataAccessException.class})
    ResponseEntity<ProblemDetail> unavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ExceptionHandler(MemberController.InvalidMemberIdException.class)
    ResponseEntity<ProblemDetail> invalidInput() {
        return error(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected() {
        return error(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (request instanceof ServletWebRequest servletRequest && servletRequest.getResponse() != null
                && servletRequest.getResponse().isCommitted()) {
            return null;
        }
        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.putAll(headers);
        responseHeaders.remove(HttpHeaders.CONTENT_LENGTH);
        responseHeaders.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        responseHeaders.setCacheControl(CacheControl.noStore());
        if (status.value() == 401 && !responseHeaders.containsHeader(HttpHeaders.WWW_AUTHENTICATE)) {
            responseHeaders.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return new ResponseEntity<>(MemberProblemDetails.create(status), responseHeaders, status);
    }

    private ResponseEntity<ProblemDetail> error(HttpStatus status) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .cacheControl(CacheControl.noStore()).body(MemberProblemDetails.create(status));
    }
}
