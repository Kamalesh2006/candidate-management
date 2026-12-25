package com.example.candidates.exception.handler;

import com.example.candidates.dto.common.ApiErrorResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import com.example.candidates.exception.domain.RequestValidationException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void unexpectedExceptionReturnsCode500MessageAndUserFriendlyReasonWithoutInternals() {
        MDC.put("requestId", "req-boom-99");
        RuntimeException internal = new RuntimeException("jdbc:mysql://secret-host/db password=nope");
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/candidates");

        ResponseEntity<ApiErrorResponse> response = handler.handleUnexpected(internal, req);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        ApiErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo(500);
        assertThat(body.message()).isEqualTo("Internal Server Error");
        assertThat(body.reason())
                .contains("unexpected error")
                .contains("req-boom-99")
                .doesNotContain("secret-host")
                .doesNotContain("password");
        assertThat(body.requestId()).isEqualTo("req-boom-99");
    }

    @Test
    void filterRequestValidationExceptionRoutesThroughGlobalHandler() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/candidates");
        RequestValidationException ex = new RequestValidationException(
                HttpStatus.PAYLOAD_TOO_LARGE, "Payload Too Large", "Body exceeds limit."
        );

        ResponseEntity<ApiErrorResponse> response = handler.handleRequestValidation(ex, req);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(413);
        assertThat(response.getBody().message()).isEqualTo("Payload Too Large");
        assertThat(response.getBody().reason()).isEqualTo("Body exceeds limit.");
    }
}
