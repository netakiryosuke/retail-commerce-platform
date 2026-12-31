package com.netakiryosuke.inventory.controller;

import java.net.URI;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

final class FrameworkProblemDetails {
    private static final Set<HttpMethod> STANDARD_METHODS = Set.of(HttpMethod.GET, HttpMethod.HEAD,
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE, HttpMethod.OPTIONS,
            HttpMethod.TRACE, HttpMethod.CONNECT);
    private static final Set<MediaType> SUPPORTED_MEDIA_TYPES = Set.of(MediaType.APPLICATION_JSON,
            MediaType.parseMediaType("application/merge-patch+json"));
    private static final DateTimeFormatter HTTP_DATE = DateTimeFormatter
            .ofPattern("EEE, dd MMM uuuu HH:mm:ss 'GMT'", Locale.US).withResolverStyle(ResolverStyle.STRICT);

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
            headers.setAllow(safeMethods(frameworkHeaders));
        }
        if (status.value() == HttpStatus.UNSUPPORTED_MEDIA_TYPE.value()) {
            headers.setAccept(safeMediaTypes(frameworkHeaders, false));
            headers.setAcceptPatch(safeMediaTypes(frameworkHeaders, true));
        }
        if (status.value() == HttpStatus.UNAUTHORIZED.value()) {
            // 401の標準challengeに上流の任意の説明や資格情報を混入させない。
            headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        if (status.value() == 413 || status.value() == 429 || status.value() == 503) {
            List<String> retryValues = frameworkHeaders.get(HttpHeaders.RETRY_AFTER);
            if (retryValues != null && retryValues.size() == 1 && validRetryAfter(retryValues.getFirst())) {
                headers.set(HttpHeaders.RETRY_AFTER, retryValues.getFirst());
            }
        }
        return ResponseEntity.status(status).headers(headers).body(problem);
    }

    private static Set<HttpMethod> safeMethods(HttpHeaders source) {
        try {
            return source.getAllow().stream().filter(STANDARD_METHODS::contains).collect(Collectors.toUnmodifiableSet());
        } catch (IllegalArgumentException exception) {
            return Set.of();
        }
    }

    private static List<MediaType> safeMediaTypes(HttpHeaders source, boolean patch) {
        try {
            List<MediaType> media = patch ? source.getAcceptPatch() : source.getAccept();
            return media.stream().map(type -> new MediaType(type.getType(), type.getSubtype()))
                    .filter(SUPPORTED_MEDIA_TYPES::contains).distinct().toList();
        } catch (IllegalArgumentException exception) {
            return List.of();
        }
    }

    private static boolean validRetryAfter(String value) {
        if (value.matches("[0-9]{1,10}")) {
            return true;
        }
        if (!value.matches("[A-Za-z]{3}, [0-9]{2} [A-Za-z]{3} [0-9]{4} [0-9]{2}:[0-9]{2}:[0-9]{2} GMT")) {
            return false;
        }
        try {
            return Objects.equals(HTTP_DATE.format(LocalDateTime.parse(value, HTTP_DATE)), value);
        } catch (DateTimeParseException exception) {
            return false;
        }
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
