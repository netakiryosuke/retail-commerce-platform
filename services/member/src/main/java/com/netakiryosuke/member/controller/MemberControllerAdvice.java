package com.netakiryosuke.member.controller;

import com.netakiryosuke.member.application.service.MemberNotFoundException;
import com.netakiryosuke.member.http.MemberProblemDetails;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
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
        responseHeaders.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        responseHeaders.setCacheControl(CacheControl.noStore());
        if (status.value() == 401) {
            responseHeaders.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        if (status.value() == 405) {
            Set<HttpMethod> allowed = new LinkedHashSet<>(headers.getAllow());
            allowed.retainAll(Set.of(HttpMethod.values()));
            responseHeaders.setAllow(allowed);
        }
        if (status.value() == 413 || status.value() == 429 || status.value() == 503) {
            copyRetryAfter(headers, responseHeaders);
        }
        return new ResponseEntity<>(MemberProblemDetails.create(status), responseHeaders, status);
    }

    private void copyRetryAfter(HttpHeaders source, HttpHeaders target) {
        String retryAfter = source.getFirst(HttpHeaders.RETRY_AFTER);
        if (retryAfter == null) {
            return;
        }
        if (retryAfter.matches("[0-9]{1,10}")) {
            target.set(HttpHeaders.RETRY_AFTER, retryAfter);
        } else if (retryAfter.matches("[A-Z][a-z]{2}, [0-9]{2} [A-Z][a-z]{2} [0-9]{4} [0-9]{2}:[0-9]{2}:[0-9]{2} GMT")) {
            try {
                ZonedDateTime date = source.getFirstZonedDateTime(HttpHeaders.RETRY_AFTER);
                if (date != null) {
                    target.setDate(HttpHeaders.RETRY_AFTER, date.toInstant().toEpochMilli());
                }
            } catch (IllegalArgumentException ignored) {
                // Malformed HTTP dates are not safe response header values.
            }
        }
    }

    private ResponseEntity<ProblemDetail> error(HttpStatus status) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .cacheControl(CacheControl.noStore()).body(MemberProblemDetails.create(status));
    }
}
