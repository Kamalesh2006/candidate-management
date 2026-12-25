package com.example.candidates.exception.handler;

import com.example.candidates.dto.common.ApiErrorResponse;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fallback for container-level /error dispatches (e.g., malformed URLs caught by Tomcat)
 * so every error response stays routed through GlobalExceptionHandler formatting and logging.
 */
@RestController
public class ApiErrorController implements ErrorController {

    private final GlobalExceptionHandler exceptionHandler;

    public ApiErrorController(GlobalExceptionHandler exceptionHandler) {
        this.exceptionHandler = exceptionHandler;
    }

    @RequestMapping("/error")
    public ResponseEntity<ApiErrorResponse> handleContainerError(HttpServletRequest request) {
        Object statusAttr = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int statusCode = (statusAttr instanceof Integer code) ? code : HttpStatus.INTERNAL_SERVER_ERROR.value();
        HttpStatus status = HttpStatus.resolve(statusCode);
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String uri = (String) request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        return exceptionHandler.handleContainerError(status, uri != null ? uri : request.getRequestURI());
    }
}
