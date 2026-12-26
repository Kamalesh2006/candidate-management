package com.example.candidates.service.idempotency;

import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.dto.candidate.CandidateResponse;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.service.candidate.CandidateService;
import com.example.candidates.service.scheduler.IdempotencyKeyCleanupJob;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:idempotency_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-idempotency-test:"
})
class IdempotencyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private CandidateService candidateService;

    @Autowired
    private CandidateRepository candidateRepository;

    @Autowired
    private IdempotencyKeyCleanupJob cleanupJob;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void duplicateRetryWithSameKeyReplaysOriginal201InsteadOf409() throws Exception {
        String key = "idem-" + UUID.randomUUID();
        String email = "idem-" + UUID.randomUUID() + "@example.com";
        String body = candidateJson("Idem", "User", email, "3.5");

        MvcResult first = mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(IdempotencyService.REPLAYED_HEADER))
                .andReturn();

        long id = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asLong();
        String location = first.getResponse().getHeader("Location");

        // Retry with same key and semantically equivalent JSON (different field order).
        String reorderedBody = """
                {
                  "skills": ["Java"],
                  "yearsExperience": 3.5,
                  "email": "%s",
                  "lastName": "User",
                  "firstName": "Idem"
                }
                """.formatted(email);

        mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reorderedBody))
                .andExpect(status().isCreated())
                .andExpect(header().string(IdempotencyService.REPLAYED_HEADER, "true"))
                .andExpect(header().string("Location", location))
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.email").value(email));
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void reusingSameKeyWithDifferentPayloadReturns422() throws Exception {
        String key = "mismatch-" + UUID.randomUUID();
        String email = "mismatch-" + UUID.randomUUID() + "@example.com";

        mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(candidateJson("First", "User", email, "3.0")))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(candidateJson("Different", "User", email, "9.0")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(422));
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void invalidIdempotencyKeyHeaderReturns400() throws Exception {
        String email = "badkey-" + UUID.randomUUID() + "@example.com";

        mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(candidateJson("Bad", "Key", email, "2.0")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, "has spaces inside")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(candidateJson("Bad", "Key", email, "2.0")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void failedCreateRollsBackKeySoRetryCanSucceed() throws Exception {
        String key = "rollback-" + UUID.randomUUID();
        String email = "rollback-" + UUID.randomUUID() + "@example.com";

        // Unknown department fails with 404 -> transaction rolls back including idempotency key.
        String badDeptBody = """
                {
                  "firstName": "Retry",
                  "lastName": "AfterFail",
                  "email": "%s",
                  "yearsExperience": 4.0,
                  "currentDepartmentCode": "DOES_NOT_EXIST",
                  "skills": ["Java"]
                }
                """.formatted(email);

        mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badDeptBody))
                .andExpect(status().isNotFound());

        // Same key succeeds once the request is corrected.
        mockMvc.perform(post("/api/v1/candidates")
                        .header(IdempotencyService.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(candidateJson("Retry", "AfterFail", email, "4.0")))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(IdempotencyService.REPLAYED_HEADER));
    }

    @Test
    void concurrentRetriesWithSameIdempotencyKeyCreateOnceAndReplayRest() throws Exception {
        int threads = 8;
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String key = "concurrent-" + suffix;
        String email = "concurrent-idem-" + suffix + "@example.com";
        CandidateRequest request = new CandidateRequest(
                "Race", "Safe", email, null, "Backend Engineer", "Acme",
                new BigDecimal("5.0"), CandidateStatus.NEW, null, null, null, List.of("Java"), null
        );

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger freshCount = new AtomicInteger();
        AtomicInteger replayedCount = new AtomicInteger();
        List<Long> returnedIds = new ArrayList<>();

        try {
            List<Future<IdempotencyService.IdempotencyResult<CandidateResponse>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(runAsHr(ready, start, () ->
                        idempotencyService.execute(
                                key,
                                "POST:/api/v1/candidates",
                                request,
                                () -> candidateService.create(request),
                                CandidateResponse::id,
                                id -> candidateService.getById(id, true)
                        )
                )));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<IdempotencyService.IdempotencyResult<CandidateResponse>> future : futures) {
                var result = future.get(15, TimeUnit.SECONDS);
                returnedIds.add(result.body().id());
                if (result.replayed()) {
                    replayedCount.incrementAndGet();
                } else {
                    freshCount.incrementAndGet();
                }
            }

            assertThat(freshCount.get()).isEqualTo(1);
            assertThat(replayedCount.get()).isEqualTo(threads - 1);
            assertThat(returnedIds).hasSize(threads).containsOnly(returnedIds.get(0));
            assertThat(candidateRepository.findEmailConflictByEmail(email)).isPresent();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cleanupJobPurgesExpiredKeysAndKeepsActiveOnes() {
        Instant now = Instant.now();
        String expiredKey = "exp-" + UUID.randomUUID();
        String activeKey = "act-" + UUID.randomUUID();

        // Insert directly via JdbcTemplate (outside an enclosing JPA transaction).
        jdbcTemplate.update(
                "INSERT INTO idempotency_keys (actor, endpoint, idempotency_key, request_hash, status, created_at, expires_at) "
                        + "VALUES (?, ?, ?, ?, 'IN_PROGRESS', ?, ?)",
                "hr", "POST:/api/v1/candidates", expiredKey, "a".repeat(64),
                Timestamp.from(now.minus(2, ChronoUnit.DAYS)), Timestamp.from(now.minus(1, ChronoUnit.DAYS))
        );
        jdbcTemplate.update(
                "INSERT INTO idempotency_keys (actor, endpoint, idempotency_key, request_hash, status, created_at, expires_at) "
                        + "VALUES (?, ?, ?, ?, 'IN_PROGRESS', ?, ?)",
                "hr", "POST:/api/v1/candidates", activeKey, "b".repeat(64),
                Timestamp.from(now), Timestamp.from(now.plus(1, ChronoUnit.DAYS))
        );

        int purged = cleanupJob.purgeExpiredKeys();
        assertThat(purged).isGreaterThanOrEqualTo(1);

        Integer expiredRemaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?", Integer.class, expiredKey
        );
        Integer activeRemaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?", Integer.class, activeKey
        );
        assertThat(expiredRemaining).isZero();
        assertThat(activeRemaining).isEqualTo(1);
    }

    private <T> Callable<T> runAsHr(CountDownLatch ready, CountDownLatch start, Callable<T> task) {
        return () -> {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(
                            "hr", "pw", List.of(new SimpleGrantedAuthority("ROLE_HR"))
                    )
            );
            try {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting for start latch");
                }
                return task.call();
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private String candidateJson(String firstName, String lastName, String email, String yearsExperience) {
        return """
                {
                  "firstName": "%s",
                  "lastName": "%s",
                  "email": "%s",
                  "yearsExperience": %s,
                  "skills": ["Java"]
                }
                """.formatted(firstName, lastName, email, yearsExperience);
    }
}
