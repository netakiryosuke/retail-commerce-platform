package com.netakiryosuke.inventory.controller;

import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

final class FrameworkProblemDetails {
    private FrameworkProblemDetails() {}

    static ResponseEntity<ProblemDetail> response(HttpStatusCode requestedStatus, HttpHeaders frameworkHeaders) {
        HttpStatusCode status = requestedStatus.isError() ? requestedStatus : HttpStatus.INTERNAL_SERVER_ERROR;
        HttpStatus standard = HttpStatus.resolve(status.value());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail(status));
        problem.setType(URI.create("about:blank"));
        problem.setTitle(standard == null ? (status.is5xxServerError() ? "Server Error" : "Client Error")
                : standard.getReasonPhrase());
        problem.setInstance(URI.create("urn:uuid:" + UUID.randomUUID()));
        problem.setProperty("code", standard == null ? "HTTP_" + status.value() : standard.name());
        problem.setProperty("correlationId", UUID.randomUUID().toString());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        headers.setCacheControl(CacheControl.noStore());
        if (status.value() == HttpStatus.METHOD_NOT_ALLOWED.value()) {
            headers.setAllow(frameworkHeaders.getAllow());
        }
        if (status.value() == HttpStatus.UNSUPPORTED_MEDIA_TYPE.value()) {
            headers.setAccept(frameworkHeaders.getAccept());
            headers.setAcceptPatch(frameworkHeaders.getAcceptPatch());
        }
        if (status.value() == HttpStatus.UNAUTHORIZED.value()) {
            // 401の標準challengeに上流の任意の説明や資格情報を混入させない。
            headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return ResponseEntity.status(status).headers(headers).body(problem);
    }

    private static String detail(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "The request is invalid.";
            case 401 -> "Authentication is required.";
            case 403 -> "The requested operation is not permitted.";
            case 404 -> "The requested resource was not found.";
            case 405 -> "The request method is not allowed.";
            case 406 -> "The requested response format is not available.";
            case 415 -> "The request media type is not supported.";
            case 503 -> "A required service is temporarily unavailable.";
            default -> status.is5xxServerError() ? "The request could not be completed." : "The request was rejected.";
        };
    }
}
