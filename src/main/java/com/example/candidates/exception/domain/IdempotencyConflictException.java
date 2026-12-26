package com.example.candidates.exception.domain;

import org.springframework.http.HttpStatus;

/**
 * Raised when an {@code Idempotency-Key} conflicts with a prior request
 * (payload mismatch -> 422, in-progress/purged resource -> 409).
 */
public class IdempotencyConflictException extends RuntimeException {

    private final HttpStatus status;
    private final String title;
    private final Integer retryAfterSeconds;

    public IdempotencyConflictException(HttpStatus status, String title, String message) {
        this(status, title, message, null);
    }

    public IdempotencyConflictException(
            HttpStatus status,
            String title,
            String message,
            Integer retryAfterSeconds
    ) {
        super(message);
        this.status = status;
        this.title = title;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getTitle() {
        return title;
    }

    public Integer getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
