package com.example.candidates.service.imports;

import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.outbox.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:bulk_import_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-bulk-import-test:"
})
class CandidateBulkImportIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CandidateImportWorkerJob workerJob;

    @Autowired
    private CandidateRepository candidateRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void csvImportStagesBatchInsertsCreatesOutboxEventsAndRecordsRowErrors() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String goodEmail1 = "bulk1-" + suffix + "@example.com";
        String goodEmail2 = "bulk2-" + suffix + "@example.com";
        String newSkill = "Elixir" + suffix;

        String csv = String.join("\n",
                "firstName,lastName,email,phone,currentTitle,currentCompany,yearsExperience,status,currentDepartmentCode,skills",
                "Asha,Nair," + goodEmail1 + ",+91-9000011111,\"Staff Engineer, Backend\",Acme,8.5,INTERVIEW,ENG,\"Java;" + newSkill + "\"",
                "Vikram,Shah," + goodEmail2 + ",,Data Engineer,Insight,4.0,NEW,DATA,\"Python|Docker\"",
                "DupInFile,User," + goodEmail1 + ",,Dev,Acme,2.0,NEW,ENG,Java",
                "DupInDb,User,ananya.rao@example.com,,Dev,Acme,3.0,NEW,ENG,Java",
                "BadEmail,User,not-an-email,,Dev,Acme,2.0,NEW,ENG,Java",
                "BadDept,User,baddept-" + suffix + "@example.com,,Dev,Acme,2.0,NEW,NO_SUCH_DEPT,Java"
        );

        MockMultipartFile file = new MockMultipartFile(
                "file", "candidates.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)
        );

        MvcResult submitted = mockMvc.perform(multipart("/api/v1/candidates/imports").file(file))
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.totalRows").value(6))
                .andReturn();

        long jobId = objectMapper.readTree(submitted.getResponse().getContentAsString()).get("id").asLong();

        // Duplicate upload of identical CSV within 24h is rejected with 409 Conflict.
        mockMvc.perform(multipart("/api/v1/candidates/imports").file(file))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.reason").value(org.hamcrest.Matchers.containsString("job #" + jobId)));

        long outboxBefore = outboxEventRepository.count();

        // Process job via multi-pod safe SKIP LOCKED batch worker.
        assertThat(workerJob.processNextAvailableJob()).isTrue();
        assertThat(workerJob.processNextAvailableJob()).isFalse();

        // Job completed with 2 succeeded, 4 row errors, staged file cleaned up.
        mockMvc.perform(get("/api/v1/candidates/imports/{id}", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED_WITH_ERRORS"))
                .andExpect(jsonPath("$.totalRows").value(6))
                .andExpect(jsonPath("$.processedRows").value(6))
                .andExpect(jsonPath("$.succeededRows").value(2))
                .andExpect(jsonPath("$.failedRows").value(4));

        Integer stagedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM import_job_files WHERE job_id = ?", Integer.class, jobId
        );
        assertThat(stagedCount).isZero();

        // Both valid candidates persisted, plus 2 outbox events queued for Kafka -> ES indexing.
        var c1 = candidateRepository.findEmailConflictByEmail(goodEmail1);
        var c2 = candidateRepository.findEmailConflictByEmail(goodEmail2);
        assertThat(c1).isPresent();
        assertThat(c2).isPresent();
        assertThat(outboxEventRepository.count()).isEqualTo(outboxBefore + 2);

        // Quoted comma title and semicolon skills persisted properly.
        var loaded1 = candidateRepository.findWithSkillsById(c1.get().id()).orElseThrow();
        assertThat(loaded1.getCurrentTitle()).isEqualTo("Staff Engineer, Backend");
        assertThat(loaded1.getSkills()).extracting(s -> s.getNormalizedName())
                .containsExactlyInAnyOrder("java", newSkill.toLowerCase());

        // Row-level errors endpoint works and paginates.
        mockMvc.perform(get("/api/v1/candidates/imports/{id}/errors", jobId)
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.items[0].rowNumber").value(3))
                .andExpect(jsonPath("$.items[3].rowNumber").value(6));
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void rejectsNonCsvAndMissingRequiredHeaders() throws Exception {
        MockMultipartFile txt = new MockMultipartFile(
                "file", "notes.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/v1/candidates/imports").file(txt))
                .andExpect(status().isBadRequest());

        MockMultipartFile missingHeader = new MockMultipartFile(
                "file", "bad.csv", "text/csv", "firstName,lastName\nA,B\n".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/v1/candidates/imports").file(missingHeader))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "recruiter", roles = "RECRUITER")
    void recruiterIsForbiddenFromBulkImportEndpoints() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "c.csv", "text/csv",
                "firstName,lastName,email,yearsExperience\nA,B,a@example.com,2.0\n".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/v1/candidates/imports").file(file))
                .andExpect(status().isForbidden());
    }
}
