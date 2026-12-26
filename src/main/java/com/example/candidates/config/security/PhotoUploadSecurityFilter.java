package com.example.candidates.config.security;

import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.RequestValidationException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.MultipartResolver;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.util.WebUtils;

import java.io.IOException;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Post-authentication security filter for {@code PUT /api/v1/candidates/{id}/photo}.
 * Runs strictly after Spring Security's {@code AuthorizationFilter} so unauthenticated (401)
 * and unauthorized (403) requests never trigger multipart parsing or image decoding.
 *
 * <p>Registered explicitly inside {@link SecurityConfig} (NOT annotated with {@code @Component})
 * to ensure it executes exactly once in the security chain.
 */
public class PhotoUploadSecurityFilter extends OncePerRequestFilter {

    public static final String VALIDATED_PHOTO_ATTR = PhotoUploadSecurityFilter.class.getName() + ".VALIDATED_PHOTO";

    private static final Pattern CANDIDATE_PHOTO_URI = Pattern.compile("^/api/v1/candidates/\\d+/photo$");
    private static final String EXPECTED_PART_NAME = "file";

    private final PhotoSecurityValidator photoValidator;
    private final MultipartResolver multipartResolver;
    private final HandlerExceptionResolver exceptionResolver;

    public PhotoUploadSecurityFilter(
            PhotoSecurityValidator photoValidator,
            MultipartResolver multipartResolver,
            HandlerExceptionResolver exceptionResolver
    ) {
        this.photoValidator = photoValidator;
        this.multipartResolver = multipartResolver;
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"PUT".equals(request.getMethod())
                || request.getRequestURI() == null
                || !CANDIDATE_PHOTO_URI.matcher(request.getRequestURI()).matches();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        boolean resolvedHere = false;
        MultipartHttpServletRequest multipartRequest = null;

        try {
            MultipartHttpServletRequest existing = WebUtils.getNativeRequest(request, MultipartHttpServletRequest.class);
            if (existing != null) {
                multipartRequest = existing;
            } else {
                if (!multipartResolver.isMultipart(request)) {
                    reject(request, response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type",
                            "Content-Type must be multipart/form-data for profile photo uploads.");
                    return;
                }
                multipartRequest = multipartResolver.resolveMultipart(request);
                resolvedHere = true;
            }

            Set<String> filePartNames = multipartRequest.getFileMap().keySet();
            if (filePartNames.size() != 1 || !filePartNames.contains(EXPECTED_PART_NAME)) {
                reject(request, response, HttpStatus.BAD_REQUEST, "Invalid Request",
                        "Upload must contain exactly one multipart file part named 'file'.");
                return;
            }
            if (!multipartRequest.getParameterMap().isEmpty()) {
                reject(request, response, HttpStatus.BAD_REQUEST, "Invalid Request",
                        "Unexpected form parameters are not allowed on photo upload.");
                return;
            }
            if (multipartRequest.getFiles(EXPECTED_PART_NAME).size() != 1) {
                reject(request, response, HttpStatus.BAD_REQUEST, "Invalid Request",
                        "Only a single profile photo file may be uploaded at a time.");
                return;
            }

            MultipartFile file = multipartRequest.getFile(EXPECTED_PART_NAME);
            PhotoSecurityValidator.ValidatedPhoto validated = photoValidator.validate(file);
            multipartRequest.setAttribute(VALIDATED_PHOTO_ATTR, validated);

            filterChain.doFilter(multipartRequest, response);
        } catch (MaxUploadSizeExceededException ex) {
            exceptionResolver.resolveException(request, response, null, ex);
        } catch (MultipartException ex) {
            reject(request, response, HttpStatus.BAD_REQUEST, "Malformed Multipart Request",
                    "Uploaded multipart photo payload is malformed or incomplete.");
        } catch (InvalidRequestException | RequestValidationException ex) {
            exceptionResolver.resolveException(request, response, null, ex);
        } finally {
            if (resolvedHere && multipartRequest != null) {
                multipartResolver.cleanupMultipart(multipartRequest);
            }
        }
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
