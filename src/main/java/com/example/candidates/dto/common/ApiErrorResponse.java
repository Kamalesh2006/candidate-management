package com.example.candidates.dto.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.Map;

/**
 * Unified JSON error envelope returned by controllers, Spring Security handlers,
 * and pre-servlet filters: { code, message, reason, [fieldErrors], requestId, timestamp }.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiErrorResponse(
        int code,
        String message,
        String reason,
        Map<String, String> fieldErrors,
        String requestId,
        Instant timestamp
) {
    public static ApiErrorResponse of(HttpStatus status, String message, String reason) {
        return new ApiErrorResponse(
                status.value(),
                message,
                reason,
                null,
                MDC.get("requestId"),
                Instant.now()
        );
    }

    public static ApiErrorResponse withFieldErrors(
            HttpStatus status,
            String message,
            String reason,
            Map<String, String> fieldErrors
    ) {
        return new ApiErrorResponse(
                status.value(),
                message,
                reason,
                fieldErrors,
                MDC.get("requestId"),
                Instant.now()
        );
    }
}
