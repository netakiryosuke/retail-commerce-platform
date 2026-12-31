package com.netakiryosuke.member.controller;

import com.netakiryosuke.member.application.service.MemberNotFoundException;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = MemberController.class)
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
class MemberControllerAdvice {
    @ExceptionHandler(MemberNotFoundException.class)
    ResponseEntity<ErrorResponse> notFound() {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ErrorResponse> forbidden() {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN");
    }

    @ExceptionHandler(IdentityUnavailableException.class)
    ResponseEntity<ErrorResponse> unavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE");
    }

    @ExceptionHandler(MemberController.InvalidMemberIdException.class)
    ResponseEntity<ErrorResponse> invalidInput() {
        return error(HttpStatus.valueOf(422), "INVALID_INPUT");
    }

    private ResponseEntity<ErrorResponse> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(new ErrorResponse(code, UUID.randomUUID().toString()));
    }

    record ErrorResponse(
        String code,
        String correlationId
    ) {
    }
}
