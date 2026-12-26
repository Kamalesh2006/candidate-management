package com.example.candidates.controller.candidate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CandidateApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void unauthenticatedRequestsReturn401ProblemDetail() throws Exception {
        mockMvc.perform(get("/api/v1/candidates"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("Authentication Required"))
                .andExpect(jsonPath("$.reason").isNotEmpty());
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void fullCrudSegregatedDetailsAndDepartmentTransferLifecycle() throws Exception {
        String createBody = """
                {
                  "firstName": "Neha",
                  "lastName": "Kapoor",
                  "email": "neha.kapoor@example.com",
                  "phone": "+91-9811002233",
                  "currentTitle": "Senior Backend Engineer",
                  "currentCompany": "VectorPay",
                  "yearsExperience": 6.0,
                  "status": "SCREENING",
                  "currentDepartmentCode": "ENG",
                  "resumeUrl": "https://example.com/resumes/neha.pdf",
                  "notes": "Referred by platform lead.",
                  "skills": ["Java", "Spring Boot", "GraphQL"]
                }
                """;

        MvcResult createdResult = mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/candidates/")))
                .andExpect(jsonPath("$.email").value("neha.kapoor@example.com"))
                .andExpect(jsonPath("$.currentDepartment.code").value("ENG"))
                .andExpect(jsonPath("$.expectedSalary").doesNotExist())
                .andExpect(jsonPath("$.skills", hasSize(3)))
                .andReturn();

        long candidateId = objectMapper.readTree(createdResult.getResponse().getContentAsString())
                .get("id").asLong();

        // HR upserts and reads full whereabouts
        mockMvc.perform(put("/api/v1/candidates/{id}/whereabouts", candidateId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "addressLine": "42 Residency Road",
                                  "city": "Bengaluru",
                                  "state": "Karnataka",
                                  "country": "India",
                                  "postalCode": "560025",
                                  "workMode": "HYBRID",
                                  "preferredLocation": "Bengaluru"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.addressLine").value("42 Residency Road"))
                .andExpect(jsonPath("$.fullAddressRedacted").value(false));

        // HR upserts and reads compensation
        mockMvc.perform(put("/api/v1/candidates/{id}/compensation", candidateId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "currentSalary": 2400000.00,
                                  "expectedSalary": 2900000.00,
                                  "currency": "INR",
                                  "noticePeriodDays": 60
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expectedSalary").value(2900000.00))
                .andExpect(jsonPath("$.currency").value("INR"));

        // Department transfer closes previous assignment and appends new one
        mockMvc.perform(post("/api/v1/candidates/{id}/department-transfers", candidateId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "departmentCode": "PLATFORM",
                                  "roleTitle": "Staff Platform Engineer",
                                  "effectiveDate": "2026-12-20",
                                  "notes": "Internal role transition"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.departmentCode").value("PLATFORM"))
                .andExpect(jsonPath("$.current").value(true));

        mockMvc.perform(get("/api/v1/candidates/{id}/department-history", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));

        // Soft delete and restore
        mockMvc.perform(delete("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/candidates/{id}/restore", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(false));
    }

    @Test
    @WithMockUser(username = "recruiter", roles = "RECRUITER")
    void recruiterGetsRedactedWhereaboutsAndForbiddenOnCompensationAndArchive() throws Exception {
        // First set full whereabouts? Seed candidate 1 has city='Bengaluru', no street yet.
        mockMvc.perform(get("/api/v1/candidates/1/whereabouts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.city").value("Bengaluru"))
                .andExpect(jsonPath("$.addressLine").doesNotExist())
                .andExpect(jsonPath("$.postalCode").doesNotExist())
                .andExpect(jsonPath("$.fullAddressRedacted").value(true));

        // Compensation blocked for recruiter
        mockMvc.perform(get("/api/v1/candidates/1/compensation"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("Access Denied"));

        // Salary inference filter blocked for recruiter (via unified filterBy JSON array)
        mockMvc.perform(get("/api/v1/candidates")
                        .param("filterBy", "[{\"filterBy\":\"expectedSalary\",\"operation\":\">=\",\"value\":2000000}]"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/candidates/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "filterBy": [{ "columnName": "expectedSalary", "operation": ">=", "value": 1000000 }] }
                                """))
                .andExpect(status().isForbidden());

        // Archive blocked for recruiter
        mockMvc.perform(delete("/api/v1/candidates/1"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "interviewer", roles = "INTERVIEWER")
    void interviewerIsReadOnlyAndSeesCoreProfileAndDepartmentHistoryOnly() throws Exception {
        mockMvc.perform(get("/api/v1/candidates/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentDepartment.code").value("ENG"));

        mockMvc.perform(get("/api/v1/candidates/1/department-history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));

        mockMvc.perform(get("/api/v1/candidates/1/whereabouts"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/candidates/1/compensation"))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/candidates/1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "OFFERED" }
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void hrCanSearchWithSalaryDepartmentHistoryAndFilterBy() throws Exception {
        mockMvc.perform(post("/api/v1/candidates/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "search": "java",
                                  "filterBy": [
                                    { "columnName": "previousDepartment", "operation": "=", "value": "PLATFORM" },
                                    { "columnName": "expectedSalary", "operation": ">=", "value": 2500000 },
                                    { "columnName": "city", "operation": "contains", "value": "beng" },
                                    { "columnName": "workMode", "operation": "in", "value": ["HYBRID", "REMOTE"] }
                                  ],
                                  "sort": [{ "field": "yearsExperience", "direction": "DESC" }],
                                  "page": 0,
                                  "size": 10
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].email").value("ananya.rao@example.com"));

        mockMvc.perform(get("/api/v1/departments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code", hasItem("ENG")));
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void validationConflictsOptimisticLockingAndCursorPaginationWork() throws Exception {
        // Invalid input -> 400
        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "firstName": "", "email": "bad-email", "yearsExperience": -2.0 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Validation Failed"))
                .andExpect(jsonPath("$.reason").isNotEmpty());

        // Duplicate email -> 409
        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "firstName": "A", "lastName": "B", "email": "ananya.rao@example.com", "yearsExperience": 3.0 }
                                """))
                .andExpect(status().isConflict());

        // Stale optimistic lock version -> 409
        MvcResult getRes = mockMvc.perform(get("/api/v1/candidates/1"))
                .andExpect(status().isOk())
                .andReturn();
        long currentVersion = objectMapper.readTree(getRes.getResponse().getContentAsString())
                .get("version").asLong();

        mockMvc.perform(patch("/api/v1/candidates/1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "OFFERED", "expectedVersion": %d }
                                """.formatted(currentVersion + 5)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("Concurrent Modification"));

        // Unified cursor pagination directly inside GET /api/v1/candidates using JSON filterBy + sort
        java.util.Set<Long> seenFiltered = new java.util.LinkedHashSet<>();
        String filteredCursor = null;
        int filteredPages = 0;
        while (true) {
            var req = get("/api/v1/candidates")
                    .param("filterBy", "[{\"filterBy\":\"skills\",\"operation\":\"=\",\"value\":\"Java\"}]")
                    .param("sortBy", "yearsExperience")
                    .param("sortDir", "desc")
                    .param("size", "2");
            if (filteredCursor != null) {
                req.param("cursor", filteredCursor);
            }
            JsonNode body = objectMapper.readTree(mockMvc.perform(req)
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString());
            for (JsonNode item : body.get("items")) {
                assertThat(seenFiltered.add(item.get("id").asLong())).isTrue();
            }
            filteredPages++;
            if (!body.get("hasMore").asBoolean()) {
                assertThat(body.get("nextCursor").isNull()).isTrue();
                break;
            }
            // Capture cursor to verify mismatch check once below
            filteredCursor = body.get("nextCursor").asText();
            if (filteredPages == 1) {
                // Reusing cursor with a different sortBy must fail loudly with 400
                mockMvc.perform(get("/api/v1/candidates")
                                .param("filterBy", "[{\"filterBy\":\"skills\",\"operation\":\"=\",\"value\":\"Java\"}]")
                                .param("sortBy", "lastName")
                                .param("sortDir", "desc")
                                .param("size", "2")
                                .param("cursor", filteredCursor))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value(400))
                        .andExpect(jsonPath("$.reason", containsString("Cursor does not match")));
            }
        }
        assertThat(seenFiltered).hasSize(6);
        assertThat(filteredPages).isEqualTo(3);

        // Verify exact user-requested department IN syntax works with GET filterBy JSON array
        mockMvc.perform(get("/api/v1/candidates")
                        .param("filterBy", "[{\"filterBy\":\"Department\",\"operation\":\"IN\",\"value\":[\"ENG\",\"PRODUCT\"]}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4));

        // Extra injected JSON fields in request body -> 400 Unknown JSON Field
        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Safe",
                                  "lastName": "User",
                                  "email": "safe.user@example.com",
                                  "yearsExperience": 3.0,
                                  "isAdmin": true
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Unknown JSON Field"))
                .andExpect(jsonPath("$.reason", containsString("isAdmin")));

        // Extra injected JSON fields inside GET filterBy JSON array -> 400
        mockMvc.perform(get("/api/v1/candidates")
                        .param("filterBy", "[{\"filterBy\":\"Department\",\"operation\":\"IN\",\"value\":[\"ENG\"],\"extra\":\"hack\"}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason", containsString("Invalid JSON array")));

        // 500-char email is rejected at @Valid layer (400 Validation Failed), never hits DB
        String email500 = "a".repeat(488) + "@example.com";
        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Long",
                                  "lastName": "Email",
                                  "email": "%s",
                                  "yearsExperience": 2.0
                                }
                                """.formatted(email500)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors.email").exists());

        // Duplicate JSON keys inside one payload -> 400 Duplicate JSON Field
        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Dup",
                                  "lastName": "Key",
                                  "email": "one@example.com",
                                  "email": "two@example.com",
                                  "yearsExperience": 2.0
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Duplicate JSON Field"));

        // Unified cursor inside POST /api/v1/candidates/search with filterBy
        JsonNode firstPostPage = objectMapper.readTree(mockMvc.perform(post("/api/v1/candidates/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "filterBy": [{ "columnName": "skills", "operation": "=", "value": "Java" }],
                                  "sort": [{ "field": "yearsExperience", "direction": "DESC" }],
                                  "size": 3
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                .andReturn().getResponse().getContentAsString());

        mockMvc.perform(post("/api/v1/candidates/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "filterBy": [{ "columnName": "skills", "operation": "=", "value": "Java" }],
                                  "sort": [{ "field": "yearsExperience", "direction": "DESC" }],
                                  "size": 3,
                                  "cursor": "%s"
                                }
                                """.formatted(firstPostPage.get("nextCursor").asText())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.totalElements").isEmpty());
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void exportCsvRespectsFiltersAndRoundTripHeaders() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/candidates/export")
                        .param("filterBy", "[{\"columnName\":\"department\",\"operation\":\"=\",\"value\":\"PLATFORM\"}]"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"candidates.csv\""))
                .andReturn();

        String csv = result.getResponse().getContentAsString();
        assertThat(result.getResponse().getContentType()).startsWith("text/csv");
        assertThat(csv).startsWith("firstName,lastName,email,phone,currentTitle,currentCompany,yearsExperience,status,currentDepartmentCode,resumeUrl,notes,skills");
        assertThat(csv).contains("karthik.s@example.com");
        assertThat(csv).contains("sneha.kulkarni@example.com");
        assertThat(csv).doesNotContain("ananya.rao@example.com");
        assertThat(csv).doesNotContain("arjun.verma@example.com");
    }

    @Test
    @WithMockUser(username = "recruiter", roles = "RECRUITER")
    void recruiterIsForbiddenFromExportCsv() throws Exception {
        mockMvc.perform(get("/api/v1/candidates/export"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void bulkDeleteAndRestoreProcessValidIdsAndReportSkippedOnes() throws Exception {
        mockMvc.perform(post("/api/v1/candidates/bulk-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [1, 2, 2, 999999]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.succeeded", hasSize(2)))
                .andExpect(jsonPath("$.succeeded", hasItem(1)))
                .andExpect(jsonPath("$.succeeded", hasItem(2)))
                .andExpect(jsonPath("$.skipped", hasSize(1)))
                .andExpect(jsonPath("$.skipped[0]").value(999999));

        mockMvc.perform(get("/api/v1/candidates/{id}", 1))
                .andExpect(status().isNotFound());

        // Already-archived ids are skipped, not re-archived
        mockMvc.perform(post("/api/v1/candidates/bulk-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [1]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.succeeded", hasSize(0)))
                .andExpect(jsonPath("$.skipped[0]").value(1));

        mockMvc.perform(post("/api/v1/candidates/bulk-restore")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [1, 2, 3]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.succeeded", hasSize(2)))
                .andExpect(jsonPath("$.skipped[0]").value(3));

        mockMvc.perform(get("/api/v1/candidates/{id}", 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(false));
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void bulkDeleteRejectsEmptyNullAndOversizedIdLists() throws Exception {
        mockMvc.perform(post("/api/v1/candidates/bulk-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": []}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/candidates/bulk-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [1, null]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/candidates/bulk-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [0]}"))
                .andExpect(status().isBadRequest());

        String oversized = java.util.stream.LongStream.rangeClosed(1, 101)
                .mapToObj(Long::toString)
                .collect(java.util.stream.Collectors.joining(",", "{\"ids\": [", "]}"));
        mockMvc.perform(post("/api/v1/candidates/bulk-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversized))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "recruiter", roles = "RECRUITER")
    void recruiterIsForbiddenFromBulkDeleteAndRestore() throws Exception {
        mockMvc.perform(post("/api/v1/candidates/bulk-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [1]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/candidates/bulk-restore")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [1]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void openApiDocsArePubliclyAccessible() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).contains("/api/v1/candidates/{candidateId}/compensation");
    }
}
