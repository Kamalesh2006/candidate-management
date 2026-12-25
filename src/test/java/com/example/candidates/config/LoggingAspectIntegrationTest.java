package com.example.candidates.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class LoggingAspectIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void infoLogsRecordOutcomeWithoutLeakingPiiSalaryOrAddress(CapturedOutput output) throws Exception {
        String secretEmail = "private.candidate.pii@example.com";
        String secretPhone = "+91-9988776655";
        String secretNotes = "Confidential note";
        String secretAddress = "99 Secret Street";
        String secretSalary = "3456789";

        String payload = """
                {
                  "firstName": "Riya",
                  "lastName": "Sen",
                  "email": "%s",
                  "phone": "%s",
                  "yearsExperience": 4.0,
                  "status": "SCREENING",
                  "notes": "%s",
                  "skills": ["Java", "Spring Boot"]
                }
                """.formatted(secretEmail, secretPhone, secretNotes);

        MvcResult created = mockMvc.perform(post("/api/v1/candidates")
                        .header(RequestCorrelationFilter.REQUEST_ID_HEADER, "trace-abc-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().string(RequestCorrelationFilter.REQUEST_ID_HEADER, "trace-abc-123"))
                .andReturn();

        long id = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(created.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(put("/api/v1/candidates/{id}/whereabouts", id)
                        .header(RequestCorrelationFilter.REQUEST_ID_HEADER, "trace-addr-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "addressLine": "%s", "city": "Pune", "postalCode": "411001", "workMode": "HYBRID" }
                                """.formatted(secretAddress)))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/candidates/{id}/compensation", id)
                        .header(RequestCorrelationFilter.REQUEST_ID_HEADER, "trace-comp-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "currentSalary": %s.00, "expectedSalary": %s.00, "currency": "INR" }
                                """.formatted(secretSalary, secretSalary)))
                .andExpect(status().isOk());

        String logs = output.getAll();
        assertThat(logs)
                .contains("[trace-abc-123]")
                .contains("INFO")
                .contains("REQ   CandidateController.create() outcome=OK")
                .doesNotContain("ENTER CandidateController.create()")
                .doesNotContain(secretEmail)
                .doesNotContain(secretPhone)
                .doesNotContain(secretNotes)
                .doesNotContain(secretAddress)
                .doesNotContain(secretSalary);

        assertThat(Files.exists(Path.of("logs", "candidate-management.log"))).isTrue();
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void duplicateEmailWarningRedactsEmailAddressAndUsesWarnLevel(CapturedOutput output) throws Exception {
        String duplicateEmail = "ananya.rao@example.com";
        mockMvc.perform(post("/api/v1/candidates")
                        .header(RequestCorrelationFilter.REQUEST_ID_HEADER, "req-dup-409")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "firstName": "A", "lastName": "B", "email": "%s", "yearsExperience": 4.0 }
                                """.formatted(duplicateEmail)))
                .andExpect(status().isConflict());

        assertThat(output.getAll())
                .contains("[req-dup-409]")
                .contains("WARN")
                .contains("DuplicateResourceException")
                .contains("[REDACTED_EMAIL]")
                .doesNotContain(duplicateEmail);
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void notFoundLogsOnceAtWarnAndRethrowsWithoutInterference(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/v1/candidates/{id}", 999999)
                        .header(RequestCorrelationFilter.REQUEST_ID_HEADER, "req-missing-404"))
                .andExpect(status().isNotFound());

        assertThat(output.getAll())
                .contains("[req-missing-404]")
                .contains("WARN")
                .contains("REQ   CandidateController.getById() outcome=CLIENT_ERROR")
                .contains("ResourceNotFoundException")
                .doesNotContain("SERVER_ERROR")
                .doesNotContain("] ERROR ");
    }

    @Test
    void redactSensitiveMasksEmailsPhonesAndNewlines() {
        String sanitized = LoggingAspect.redactSensitive(
                "Conflict for jane.doe@example.com phone +91-9845012345\nforged line"
        );
        assertThat(sanitized)
                .contains("[REDACTED_EMAIL]")
                .contains("[REDACTED_PHONE]")
                .doesNotContain("jane.doe@example.com")
                .doesNotContain("9845012345")
                .doesNotContain("\n");
    }

    @Test
    @WithMockUser(username = "interviewer", roles = "INTERVIEWER")
    void correlationFilterSanitizesUnsafeRequestIdHeader() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/skills")
                        .header(RequestCorrelationFilter.REQUEST_ID_HEADER, "bad\r\nforged-log-line"))
                .andExpect(status().isOk())
                .andReturn();

        String echoed = result.getResponse().getHeader(RequestCorrelationFilter.REQUEST_ID_HEADER);
        assertThat(echoed)
                .isNotNull()
                .doesNotContain("\r")
                .doesNotContain("\n")
                .matches("^[a-zA-Z0-9_-]{1,64}$");
    }
}
