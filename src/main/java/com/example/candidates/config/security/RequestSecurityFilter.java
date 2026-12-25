package com.example.candidates.config.security;

import com.example.candidates.exception.domain.RequestValidationException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pre-servlet transport-level security filter. Delegates rejections straight to
 * {@code GlobalExceptionHandler} via {@link HandlerExceptionResolver} so every error
 * shares a single JSON format and structured log entry.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestSecurityFilter extends OncePerRequestFilter {

    private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH");
    private static final Pattern CANDIDATE_BY_ID_URI = Pattern.compile("^/api/v1/candidates/\\d+$");
    private static final Set<String> LIST_QUERY_PARAMS = Set.of("q", "filterBy", "page", "size", "cursor", "sortBy", "sortDir");
    private static final Set<String> CURSOR_QUERY_PARAMS = Set.of("cursor", "size");
    private static final Set<String> GET_BY_ID_QUERY_PARAMS = Set.of("includeArchived");

    private final HandlerExceptionResolver exceptionResolver;
    private final long maxBodyBytes;
    private final int maxQueryLength;

    public RequestSecurityFilter(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver,
            @Value("${app.security.request.max-body-bytes:65536}") long maxBodyBytes,
            @Value("${app.security.request.max-query-length:2048}") int maxQueryLength
    ) {
        this.exceptionResolver = exceptionResolver;
        this.maxBodyBytes = maxBodyBytes;
        this.maxQueryLength = maxQueryLength;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        applySecurityHeaders(request, response);

        String uri = request.getRequestURI();
        if (uri != null && uri.startsWith("/api/")) {
            if (containsForbiddenChars(uri)) {
                reject(request, response, HttpStatus.BAD_REQUEST, "Invalid Request URI",
                        "Request URI contains disallowed control characters.");
                return;
            }

            String query = request.getQueryString();
            if (query != null) {
                if (query.length() > maxQueryLength) {
                    reject(request, response, HttpStatus.URI_TOO_LONG, "URI Too Long",
                            "Query string exceeds maximum allowed length of " + maxQueryLength + " characters.");
                    return;
                }
                if (containsForbiddenChars(query)) {
                    reject(request, response, HttpStatus.BAD_REQUEST, "Invalid Query String",
                            "Query string contains disallowed control characters.");
                    return;
                }
            }

            if (hasDisallowedQueryParam(request, uri)) {
                reject(request, response, HttpStatus.BAD_REQUEST, "Unknown Query Parameter",
                        "One or more query parameters are not allowed for this endpoint.");
                return;
            }

            long contentLength = request.getContentLengthLong();
            if (contentLength > maxBodyBytes) {
                reject(request, response, HttpStatus.PAYLOAD_TOO_LARGE, "Payload Too Large",
                        "Request body exceeds maximum allowed size of " + maxBodyBytes + " bytes.");
                return;
            }

            if (requiresJsonContentType(request, contentLength)) {
                String contentType = request.getContentType();
                if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith(MediaType.APPLICATION_JSON_VALUE)) {
                    reject(request, response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type",
                            "Content-Type must be application/json for requests with a body.");
                    return;
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private void applySecurityHeaders(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");

        String uri = request.getRequestURI();
        if (uri != null && uri.startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("Pragma", "no-cache");
        }
    }

    private boolean hasDisallowedQueryParam(HttpServletRequest request, String uri) {
        Enumeration<String> names = request.getParameterNames();
        if (!names.hasMoreElements()) {
            return false;
        }
        Set<String> allowed = allowedQueryParams(request.getMethod(), uri);
        while (names.hasMoreElements()) {
            if (!allowed.contains(names.nextElement())) {
                return true;
            }
        }
        return false;
    }

    private Set<String> allowedQueryParams(String method, String uri) {
        if ("GET".equals(method)) {
            if ("/api/v1/candidates".equals(uri)) {
                return LIST_QUERY_PARAMS;
            }
            if ("/api/v1/candidates/cursor".equals(uri)) {
                return CURSOR_QUERY_PARAMS;
            }
            if (CANDIDATE_BY_ID_URI.matcher(uri).matches()) {
                return GET_BY_ID_QUERY_PARAMS;
            }
        }
        return Set.of();
    }

    private boolean requiresJsonContentType(HttpServletRequest request, long contentLength) {
        if (!BODY_METHODS.contains(request.getMethod())) {
            return false;
        }
        String transferEncoding = request.getHeader("Transfer-Encoding");
        boolean isChunked = transferEncoding != null && transferEncoding.toLowerCase(Locale.ROOT).contains("chunked");
        return contentLength > 0 || isChunked;
    }

    private boolean containsForbiddenChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '\0' || ch == '\r' || ch == '\n') {
                return true;
            }
        }
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("%00") || lower.contains("%0d") || lower.contains("%0a");
    }

    private void reject(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String message,
            String reason
    ) {
        exceptionResolver.resolveException(
                request,
                response,
                null,
                new RequestValidationException(status, message, reason)
        );
    }
}
