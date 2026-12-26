package com.example.candidates.service.candidate;

import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.dto.candidate.CandidateResponse;
import com.example.candidates.exception.domain.DuplicateResourceException;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.skill.SkillRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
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

/**
 * Verifies real concurrent candidate creation against the H2 MODE=MySQL test database:
 * 1. Distinct candidates sharing brand-new skills (passed in opposing orders) all succeed.
 * 2. Simultaneous creates with the same email produce exactly one row and clean conflicts for the rest.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:concurrent_create_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-concurrent-test:"
})
class CandidateConcurrentCreateIntegrationTest {

    @Autowired
    private CandidateService candidateService;

    @Autowired
    private CandidateRepository candidateRepository;

    @Autowired
    private SkillRepository skillRepository;

    @Test
    void concurrentCreatesWithSameBrandNewSkillsAllSucceedWithoutConflicts() throws Exception {
        int threads = 8;
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String skillA = "SkillA-" + suffix;
        String skillB = "SkillB-" + suffix;
        String skillC = "SkillC-" + suffix;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Long> createdIds = new ArrayList<>();

        try {
            List<Future<CandidateResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int idx = i;
                // Alternate skill ordering to verify deterministic sorted locking prevents deadlocks.
                List<String> skills = (idx % 2 == 0)
                        ? List.of(skillA, skillB, skillC)
                        : List.of(skillC, skillB, skillA);
                CandidateRequest request = requestFor("skill-race-" + idx + "-" + suffix + "@example.com", skills);
                futures.add(pool.submit(runWithAuth(ready, start, () -> candidateService.create(request))));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<CandidateResponse> future : futures) {
                CandidateResponse response = future.get(15, TimeUnit.SECONDS);
                createdIds.add(response.id());
                assertThat(response.skills()).hasSize(3);
            }

            assertThat(createdIds).hasSize(threads);
            assertThat(skillRepository.findByNormalizedNameIn(List.of(
                    skillA.toLowerCase(), skillB.toLowerCase(), skillC.toLowerCase()
            ))).hasSize(3);
        } finally {
            pool.shutdownNow();
            if (!createdIds.isEmpty()) {
                candidateRepository.deleteAllById(createdIds);
            }
        }
    }

    @Test
    void concurrentCreatesWithSameEmailPersistExactlyOneCandidate() throws Exception {
        int threads = 8;
        String email = "dup-race-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Throwable> unexpected = new ArrayList<>();
        Long createdId = null;

        try {
            List<Future<CandidateResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                CandidateRequest request = requestFor(email, List.of("Java"));
                futures.add(pool.submit(runWithAuth(ready, start, () -> candidateService.create(request))));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<CandidateResponse> future : futures) {
                try {
                    CandidateResponse created = future.get(15, TimeUnit.SECONDS);
                    succeeded.incrementAndGet();
                    createdId = created.id();
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    if (cause instanceof DuplicateResourceException || cause instanceof DataIntegrityViolationException) {
                        conflicts.incrementAndGet();
                    } else {
                        unexpected.add(cause);
                    }
                }
            }

            assertThat(unexpected).isEmpty();
            assertThat(succeeded.get()).isEqualTo(1);
            assertThat(conflicts.get()).isEqualTo(threads - 1);
            assertThat(candidateRepository.findEmailConflictByEmail(email)).isPresent();
        } finally {
            pool.shutdownNow();
            if (createdId != null) {
                candidateRepository.deleteById(createdId);
            }
        }
    }

    private <T> Callable<T> runWithAuth(CountDownLatch ready, CountDownLatch start, Callable<T> task) {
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

    private CandidateRequest requestFor(String email, List<String> skills) {
        return new CandidateRequest(
                "Load",
                "Tester",
                email,
                null,
                "Backend Engineer",
                "ScaleCorp",
                new BigDecimal("4.0"),
                CandidateStatus.NEW,
                null,
                null,
                null,
                skills,
                null
        );
    }
}
