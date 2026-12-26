package com.example.candidates.exception.handler;

import com.example.candidates.config.logging.LoggingAspect;
import com.example.candidates.dto.common.ApiErrorResponse;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import com.example.candidates.exception.domain.DuplicateResourceException;
import com.example.candidates.exception.domain.IdempotencyConflictException;
import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.RequestValidationException;
import com.example.candidates.exception.domain.ResourceNotFoundException;

/**
 * Single centralized error handler and error logger for the entire application:
 * controllers, services, Spring Security (401/403), pre-servlet filters (400/413/414/415),
 * and container-level /error dispatches all flow here.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(RequestValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleRequestValidation(
            RequestValidationException ex,
            HttpServletRequest request
    ) {
        return respond(ex.getStatus(), ex.getTitle(), ex.getMessage(), ex, request);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleAuthentication(
            AuthenticationException ex,
            HttpServletRequest request
    ) {
        return respond(
                HttpStatus.UNAUTHORIZED,
                "Authentication Required",
                "Valid credentials are required to access this resource.",
                ex,
                request
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request
    ) {
        String reason = ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : "You do not have permission to access this resource or field.";
        return respond(HttpStatus.FORBIDDEN, "Access Denied", reason, ex, request);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(
            ResourceNotFoundException ex,
            HttpServletRequest request
    ) {
        return respond(HttpStatus.NOT_FOUND, "Resource Not Found", ex.getMessage(), ex, request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleRouteNotFound(
            NoResourceFoundException ex,
            HttpServletRequest request
    ) {
        return respond(HttpStatus.NOT_FOUND, "Endpoint Not Found", "The requested URL does not exist.", ex, request);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleMaxUploadSize(
            MaxUploadSizeExceededException ex,
            HttpServletRequest request
    ) {
        return respond(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "Payload Too Large",
                "Uploaded file exceeds the maximum allowed size.",
                ex,
                request
        );
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotAllowed(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request
    ) {
        return respond(
                HttpStatus.METHOD_NOT_ALLOWED,
                "Method Not Allowed",
                "HTTP method '" + ex.getMethod() + "' is not supported for this endpoint.",
                ex,
                request
        );
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleIdempotencyConflict(
            IdempotencyConflictException ex,
            HttpServletRequest request
    ) {
        ResponseEntity<ApiErrorResponse> response = respond(ex.getStatus(), ex.getTitle(), ex.getMessage(), ex, request);
        if (ex.getRetryAfterSeconds() != null) {
            return ResponseEntity.status(ex.getStatus())
                    .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                    .body(response.getBody());
        }
        return response;
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicate(
            DuplicateResourceException ex,
            HttpServletRequest request
    ) {
        return respond(HttpStatus.CONFLICT, "Duplicate Resource", ex.getMessage(), ex, request);
    }

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRequest(
            InvalidRequestException ex,
            HttpServletRequest request
    ) {
        return respond(HttpStatus.BAD_REQUEST, "Invalid Request", ex.getMessage(), ex, request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError err : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(err.getField(), err.getDefaultMessage());
        }
        String uri = request != null ? request.getRequestURI() : "n/a";
        log.warn("API_ERROR code=400 message={} exception={} uri={} invalidFields={}",
                "Validation Failed", ex.getClass().getSimpleName(), uri, fieldErrors.keySet());
        ApiErrorResponse body = ApiErrorResponse.withFieldErrors(
                HttpStatus.BAD_REQUEST,
                "Validation Failed",
                "One or more request fields are invalid. Check fieldErrors for details.",
                fieldErrors
        );
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request
    ) {
        Map<String, String> violations = new LinkedHashMap<>();
        ex.getConstraintViolations().forEach(v ->
                violations.putIfAbsent(v.getPropertyPath().toString(), v.getMessage())
        );
        String uri = request != null ? request.getRequestURI() : "n/a";
        log.warn("API_ERROR code=400 message={} exception={} uri={} invalidFields={}",
                "Constraint Violation", ex.getClass().getSimpleName(), uri, violations.keySet());
        ApiErrorResponse body = ApiErrorResponse.withFieldErrors(
                HttpStatus.BAD_REQUEST,
                "Constraint Violation",
                "One or more query parameters are invalid.",
                violations
        );
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        String reason = "Parameter '%s' has an invalid value.".formatted(ex.getName());
        return respond(HttpStatus.BAD_REQUEST, "Invalid Parameter", reason, ex, request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableBody(
            HttpMessageNotReadableException ex,
            HttpServletRequest request
    ) {
        Throwable cause = ex.getMostSpecificCause();
        if (cause instanceof UnrecognizedPropertyException unrecognized) {
            return respond(
                    HttpStatus.BAD_REQUEST,
                    "Unknown JSON Field",
                    "Unexpected field '" + unrecognized.getPropertyName() + "' is not allowed in the request payload.",
                    ex,
                    request
            );
        }
        if (cause instanceof JsonParseException parseEx
                && parseEx.getOriginalMessage() != null
                && parseEx.getOriginalMessage().contains("Duplicate field")) {
            return respond(
                    HttpStatus.BAD_REQUEST,
                    "Duplicate JSON Field",
                    "Duplicate keys are not allowed in the JSON payload.",
                    ex,
                    request
            );
        }
        return respond(
                HttpStatus.BAD_REQUEST,
                "Malformed JSON",
                "Request body could not be parsed. Verify field types and allowed enum values.",
                ex,
                request
        );
    }

    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, OptimisticLockException.class})
    public ResponseEntity<ApiErrorResponse> handleOptimisticLock(
            Exception ex,
            HttpServletRequest request
    ) {
        return respond(
                HttpStatus.CONFLICT,
                "Concurrent Modification",
                "This candidate was modified by another request. Refresh the record and retry.",
                ex,
                request
        );
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrity(
            DataIntegrityViolationException ex,
            HttpServletRequest request
    ) {
        // Log only SQL state / error class so duplicate emails or PII values are never written to logs.
        Throwable root = ex.getMostSpecificCause();
        String sqlState = (root instanceof SQLException sqlEx) ? sqlEx.getSQLState() : "unknown";
        String uri = request != null ? request.getRequestURI() : "n/a";
        log.warn("API_ERROR code=409 message={} exception={} sqlState={} uri={}",
                "Data Conflict", root.getClass().getSimpleName(), sqlState, uri);
        ApiErrorResponse body = ApiErrorResponse.of(
                HttpStatus.CONFLICT,
                "Data Conflict",
                "The operation could not be completed because it conflicts with an existing record or database rule."
        );
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(
            Exception ex,
            HttpServletRequest request
    ) {
        String uri = request != null ? request.getRequestURI() : "n/a";
        log.error("API_ERROR code=500 message={} exception={} uri={}",
                "Internal Server Error", ex.getClass().getSimpleName(), uri, ex);
        String requestId = MDC.get("requestId");
        String reason = (requestId != null && !requestId.isBlank())
                ? "An unexpected error occurred while processing your request. Please retry or share request ID '"
                        + requestId + "' with support."
                : "An unexpected error occurred while processing your request. Please retry later.";
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", reason));
    }

    public ResponseEntity<ApiErrorResponse> handleContainerError(HttpStatus status, String uri) {
        String reason = status.is4xxClientError()
                ? "The request could not be processed."
                : "An unexpected error occurred while processing your request.";
        log.warn("API_ERROR code={} message={} uri={} source=container", status.value(), status.getReasonPhrase(), uri);
        return ResponseEntity.status(status).body(ApiErrorResponse.of(status, status.getReasonPhrase(), reason));
    }

    private ResponseEntity<ApiErrorResponse> respond(
            HttpStatus status,
            String message,
            String reason,
            Throwable ex,
            HttpServletRequest request
    ) {
        String uri = request != null ? request.getRequestURI() : "n/a";
        String safeReason = LoggingAspect.redactSensitive(reason);
        if (status.is5xxServerError()) {
            log.error("API_ERROR code={} message={} exception={} uri={} reason={}",
                    status.value(), message, ex.getClass().getSimpleName(), uri, safeReason, ex);
        } else {
            log.warn("API_ERROR code={} message={} exception={} uri={} reason={}",
                    status.value(), message, ex.getClass().getSimpleName(), uri, safeReason);
        }
        return ResponseEntity.status(status).body(ApiErrorResponse.of(status, message, reason));
    }
}
