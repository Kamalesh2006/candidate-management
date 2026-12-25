package com.example.candidates.exception.domain;

import org.springframework.http.HttpStatus;

/**
 * Typed exception for pre-servlet filter rejections (size limits, query length,
 * forbidden chars, Content-Type, unknown query params) so they route through
 * {@link GlobalExceptionHandler} just like controller/service errors.
 */
public class RequestValidationException extends RuntimeException {

    private final HttpStatus status;
    private final String title;

    public RequestValidationException(HttpStatus status, String title, String reason) {
        super(reason);
        this.status = status;
        this.title = title;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getTitle() {
        return title;
    }
}
