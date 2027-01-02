package com.netakiryosuke.productmaster.presentation;

import com.netakiryosuke.productmaster.application.service.ProductResourceNotFoundException;
import java.net.URI;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = BrandRestController.class)
public class BrandControllerAdvice {
    @ExceptionHandler(ProductResourceNotFoundException.class)
    public ResponseEntity<ProblemDetail> notFound() {
        return error(HttpStatus.NOT_FOUND, "The requested resource was not found.");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> forbidden() {
        return error(HttpStatus.FORBIDDEN, "The requested operation is not permitted.");
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ProblemDetail> unavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "A required service is unavailable.");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> invalidFormat() {
        return error(HttpStatus.BAD_REQUEST, "The request format is invalid.");
    }

    @ExceptionHandler(BrandRestController.InvalidBrandInputException.class)
    public ResponseEntity<ProblemDetail> invalidInput() {
        return error(HttpStatus.UNPROCESSABLE_CONTENT, "The request contains invalid input.");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> unexpected() {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.");
    }

    private ResponseEntity<ProblemDetail> error(HttpStatus status, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("about:blank"));
        problem.setTitle(status.getReasonPhrase());
        problem.setInstance(URI.create("urn:uuid:" + UUID.randomUUID()));
        problem.setProperty("code", status.name());
        problem.setProperty("correlationId", UUID.randomUUID().toString());
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .cacheControl(CacheControl.noStore()).body(problem);
    }
}
