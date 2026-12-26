package com.example.candidates.config.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RequestSecurityFilterTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void addsSecurityAndNoStoreHeadersOnApiResponses() throws Exception {
        mockMvc.perform(get("/api/v1/departments"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void rejectsOversizedBodyBeforeControllerAndAuth() throws Exception {
        String huge = "x".repeat(70_000);
        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(huge))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value(413))
                .andExpect(jsonPath("$.message").value("Payload Too Large"))
                .andExpect(jsonPath("$.reason").isNotEmpty());
    }

    @Test
    void rejectsOversizedQueryString() throws Exception {
        String longQuery = "a".repeat(2100);
        mockMvc.perform(get(URI.create("/api/v1/candidates?q=" + longQuery)))
                .andExpect(status().isUriTooLong())
                .andExpect(jsonPath("$.code").value(414))
                .andExpect(jsonPath("$.message").value("URI Too Long"));
    }

    @Test
    void rejectsNullByteAndCrlfInQueryString() throws Exception {
        mockMvc.perform(get(URI.create("/api/v1/candidates?q=java%00admin")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Invalid Query String"));

        mockMvc.perform(get(URI.create("/api/v1/candidates?q=java%0d%0aSet-Cookie:evil")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Invalid Query String"));
    }

    @Test
    void rejectsNonJsonContentTypeOnWriteWithBody() throws Exception {
        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("plain text payload"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value(415))
                .andExpect(jsonPath("$.message").value("Unsupported Media Type"));
    }

    @Test
    void rejectsUnknownQueryParameterBeforeController() throws Exception {
        mockMvc.perform(get("/api/v1/candidates").param("isAdmin", "true"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Unknown Query Parameter"));
    }

    @Test
    void servesStaticUiAssetsWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        mockMvc.perform(get("/styles.css"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/app.js"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/candidates/list"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache"));
        mockMvc.perform(get("/candidates/1/details"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache"));
    }

    @Test
    void unknownNonApiUrlReturns404WhileActuatorInfoStaysProtected() throws Exception {
        mockMvc.perform(get("/ckasdlfjasldkf"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("Endpoint Not Found"));

        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/candidates"))
                .andExpect(status().isUnauthorized());
    }
}
