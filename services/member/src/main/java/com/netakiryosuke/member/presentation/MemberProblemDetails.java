package com.netakiryosuke.member.presentation;

import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

public final class MemberProblemDetails {
    private MemberProblemDetails() {
    }

    public static ProblemDetail create(HttpStatusCode status) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail(status));
        problem.setType(URI.create("about:blank"));
        HttpStatus standardStatus = HttpStatus.resolve(status.value());
        problem.setTitle(standardStatus == null ? "HTTP Error" : standardStatus.getReasonPhrase());
        problem.setInstance(URI.create("urn:uuid:" + UUID.randomUUID()));
        problem.setProperty("code", code(status));
        problem.setProperty("correlationId", UUID.randomUUID().toString());
        return problem;
    }

    private static String code(HttpStatusCode status) {
        return switch (status.value()) {
            case 401 -> "UNAUTHORIZED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 400, 422 -> "INVALID_INPUT";
            case 503 -> "DEPENDENCY_UNAVAILABLE";
            case 500 -> "INTERNAL_ERROR";
            default -> "HTTP_ERROR";
        };
    }

    private static String detail(HttpStatusCode status) {
        return switch (status.value()) {
            case 401 -> "Authentication is required.";
            case 403 -> "The requested operation is not permitted.";
            case 404 -> "The requested resource is not available.";
            case 400, 422 -> "The request contains invalid input.";
            case 503 -> "A required service is unavailable.";
            case 500 -> "The request could not be completed.";
            default -> "The request could not be processed.";
        };
    }
}
