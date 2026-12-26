package com.example.candidates.config.security;

import com.example.candidates.repository.candidate.CandidateRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JwtAuthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CandidateRepository candidateRepository;

    @Test
    void loginWithConfiguredCredentialsIssuesBearerTokenAndEnforcesRbac() throws Exception {
        String hrToken = login("hr", "test-hr-pw", "ROLE_HR");

        // HR bearer token can list and create candidates without HTTP Basic.
        mockMvc.perform(get("/api/v1/candidates")
                        .header("Authorization", "Bearer " + hrToken))
                .andExpect(status().isOk());

        MvcResult created = mockMvc.perform(post("/api/v1/candidates")
                        .header("Authorization", "Bearer " + hrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Jwt",
                                  "lastName": "Verified",
                                  "email": "jwt-%s@example.com",
                                  "yearsExperience": 4.0,
                                  "skills": ["Java"]
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn();
        long createdId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();
        try {
            // Interviewer bearer token carries only ROLE_INTERVIEWER -> forbidden to create.
            String interviewerToken = login("interviewer", "test-interviewer-pw", "ROLE_INTERVIEWER");
            mockMvc.perform(post("/api/v1/candidates")
                            .header("Authorization", "Bearer " + interviewerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "firstName": "Blocked",
                                      "lastName": "User",
                                      "email": "blocked-%s@example.com",
                                      "yearsExperience": 2.0,
                                      "skills": ["Java"]
                                    }
                                    """.formatted(UUID.randomUUID())))
                    .andExpect(status().isForbidden());
        } finally {
            candidateRepository.deleteById(createdId);
        }
    }

    @Test
    void rejectsBadLoginTamperedTokenMissingAuthAndHttpBasic() throws Exception {
        // Wrong password -> 401
        mockMvc.perform(post("/api/v1/auth/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "username": "hr", "password": "wrong-password" }
                                """))
                .andExpect(status().isUnauthorized());

        // Missing auth -> 401
        mockMvc.perform(get("/api/v1/candidates"))
                .andExpect(status().isUnauthorized());

        // HTTP Basic is removed -> 401
        String basic = Base64.getEncoder().encodeToString("hr:test-hr-pw".getBytes());
        mockMvc.perform(get("/api/v1/candidates")
                        .header("Authorization", "Basic " + basic))
                .andExpect(status().isUnauthorized());

        // Tampered JWT signature -> 401
        String hrToken = login("hr", "test-hr-pw", "ROLE_HR");
        String tampered = hrToken.substring(0, hrToken.length() - 2) + (hrToken.endsWith("AA") ? "BB" : "AA");
        mockMvc.perform(get("/api/v1/candidates")
                        .header("Authorization", "Bearer " + tampered))
                .andExpect(status().isUnauthorized());
    }

    private String login(String username, String password, String expectedRole) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "username": "%s", "password": "%s" }
                                """.formatted(username, password)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.roles[0]").value(expectedRole))
                .andExpect(jsonPath("$.expiresIn").value(3600))
                .andReturn();

        String token = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("accessToken").asText();
        assertThat(token).isNotBlank();
        return token;
    }
}
