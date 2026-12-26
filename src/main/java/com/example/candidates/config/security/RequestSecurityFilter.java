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
    private static final Pattern CANDIDATE_PHOTO_URI = Pattern.compile("^/api/v1/candidates/\\d+/photo$");
    private static final Pattern CANDIDATE_PHOTO_READ_URI = Pattern.compile("^/api/v1/candidates/\\d+/photo(?:/thumbnail)?$");
    private static final Pattern IMPORT_ERRORS_URI = Pattern.compile("^/api/v1/candidates/imports/\\d+/errors$");
    private static final String IMPORT_UPLOAD_URI = "/api/v1/candidates/imports";
    private static final Set<String> LIST_QUERY_PARAMS = Set.of("q", "filterBy", "page", "size", "cursor", "sortBy", "sortDir");
    private static final Set<String> EXPORT_QUERY_PARAMS = Set.of("q", "filterBy", "sortBy", "sortDir");
    private static final Set<String> PAGE_QUERY_PARAMS = Set.of("page", "size");
    private static final Set<String> CURSOR_QUERY_PARAMS = Set.of("cursor", "size");
    private static final Set<String> GET_BY_ID_QUERY_PARAMS = Set.of("includeArchived");
    private static final long MULTIPART_FRAMING_OVERHEAD_BYTES = 65536L;

    private final HandlerExceptionResolver exceptionResolver;
    private final long maxBodyBytes;
    private final long maxImportFileBytes;
    private final long maxImportBytes;
    private final long maxPhotoFileBytes;
    private final long maxPhotoBytes;
    private final int maxQueryLength;

    public RequestSecurityFilter(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver,
            @Value("${app.security.request.max-body-bytes:65536}") long maxBodyBytes,
            @Value("${app.import.max-file-bytes:10485760}") long maxImportFileBytes,
            @Value("${app.photo.max-bytes:2097152}") long maxPhotoFileBytes,
            @Value("${app.security.request.max-query-length:2048}") int maxQueryLength
    ) {
        this.exceptionResolver = exceptionResolver;
        this.maxBodyBytes = maxBodyBytes;
        this.maxImportFileBytes = maxImportFileBytes;
        this.maxImportBytes = maxImportFileBytes + MULTIPART_FRAMING_OVERHEAD_BYTES;
        this.maxPhotoFileBytes = maxPhotoFileBytes;
        this.maxPhotoBytes = maxPhotoFileBytes + MULTIPART_FRAMING_OVERHEAD_BYTES;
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

            boolean isCsvImportUpload = "POST".equals(request.getMethod()) && IMPORT_UPLOAD_URI.equals(uri);
            boolean isPhotoUpload = "PUT".equals(request.getMethod()) && CANDIDATE_PHOTO_URI.matcher(uri).matches();
            long allowedMaxBody = isCsvImportUpload ? maxImportBytes
                    : isPhotoUpload ? maxPhotoBytes
                    : maxBodyBytes;
            long contentLength = request.getContentLengthLong();
            if (contentLength > allowedMaxBody) {
                String message = isPhotoUpload
                        ? "Profile photo exceeds the maximum allowed size of " + formatSize(maxPhotoFileBytes) + "."
                        : isCsvImportUpload
                        ? "CSV file exceeds maximum allowed size of " + formatSize(maxImportFileBytes) + "."
                        : "Request body exceeds maximum allowed size of " + formatSize(maxBodyBytes) + ".";
                reject(request, response, HttpStatus.PAYLOAD_TOO_LARGE, "Payload Too Large", message);
                return;
            }

            if (requiresJsonContentType(request, contentLength)) {
                String contentType = request.getContentType();
                String lowerContentType = contentType != null ? contentType.toLowerCase(Locale.ROOT) : "";
                if (isCsvImportUpload) {
                    if (!lowerContentType.startsWith(MediaType.MULTIPART_FORM_DATA_VALUE)) {
                        reject(request, response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type",
                                "Content-Type must be multipart/form-data for CSV imports.");
                        return;
                    }
                } else if (isPhotoUpload) {
                    if (!lowerContentType.startsWith(MediaType.MULTIPART_FORM_DATA_VALUE)) {
                        reject(request, response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type",
                                "Content-Type must be multipart/form-data for profile photo uploads.");
                        return;
                    }
                    if (!lowerContentType.contains("boundary=")) {
                        reject(request, response, HttpStatus.BAD_REQUEST, "Malformed Multipart Request",
                                "multipart/form-data Content-Type must include a boundary parameter.");
                        return;
                    }
                } else if (!lowerContentType.startsWith(MediaType.APPLICATION_JSON_VALUE)) {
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
            if ("GET".equals(request.getMethod()) && CANDIDATE_PHOTO_READ_URI.matcher(uri).matches()) {
                response.setHeader("Content-Security-Policy", "default-src 'none'; sandbox");
            }
        } else if ("/".equals(uri)
                || "/index.html".equals(uri)
                || "/app.js".equals(uri)
                || "/styles.css".equals(uri)
                || "/candidates/list".equals(uri)
                || (uri != null && uri.matches("^/candidates/\\d+/details$"))) {
            // Always revalidate UI shell assets so index.html, app.js, and styles.css stay in sync.
            response.setHeader("Cache-Control", "no-cache");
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
            if ("/api/v1/candidates/export".equals(uri)) {
                return EXPORT_QUERY_PARAMS;
            }
            if ("/api/v1/candidates/cursor".equals(uri)) {
                return CURSOR_QUERY_PARAMS;
            }
            if (CANDIDATE_BY_ID_URI.matcher(uri).matches()) {
                return GET_BY_ID_QUERY_PARAMS;
            }
            if (IMPORT_ERRORS_URI.matcher(uri).matches()) {
                return PAGE_QUERY_PARAMS;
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

    public static String formatSize(long bytes) {
        double gb = bytes / (1024.0 * 1024.0 * 1024.0);
        if (gb >= 1.0) {
            return formatDecimal(gb) + " GB";
        }
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1.0) {
            return formatDecimal(mb) + " MB";
        }
        double kb = bytes / 1024.0;
        if (kb >= 1.0) {
            return formatDecimal(kb) + " KB";
        }
        return "< 1 KB";
    }

    private static String formatDecimal(double value) {
        return value == Math.rint(value)
                ? String.valueOf((long) value)
                : String.format(Locale.ROOT, "%.1f", value);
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
