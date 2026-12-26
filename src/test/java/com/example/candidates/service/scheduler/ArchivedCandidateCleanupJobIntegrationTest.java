package com.example.candidates.service.scheduler;

import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateCompensation;
import com.example.candidates.domain.department.CandidateDepartmentHistory;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.domain.candidate.CandidateWhereabouts;
import com.example.candidates.domain.department.Department;
import com.example.candidates.domain.candidate.WorkMode;
import com.example.candidates.repository.candidate.CandidateCompensationRepository;
import com.example.candidates.repository.department.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.candidate.CandidateWhereaboutsRepository;
import com.example.candidates.repository.department.DepartmentRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:cleanup_job_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-cleanup-test:"
})
class ArchivedCandidateCleanupJobIntegrationTest {

    @Autowired
    private CandidateRepository candidateRepository;

    @Autowired
    private CandidateWhereaboutsRepository whereaboutsRepository;

    @Autowired
    private CandidateCompensationRepository compensationRepository;

    @Autowired
    private CandidateDepartmentHistoryRepository departmentHistoryRepository;

    @Autowired
    private DepartmentRepository departmentRepository;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager entityManager;

    @Test
    void purgesOnlyExpiredArchivedCandidatesInBatchesAndCascadesChildRows() {
        Instant now = Instant.parse("2026-12-25T12:00:00Z");

        Long activeId = createCandidate(false, null);
        Long recentArchivedId = createCandidate(true, now.minus(Duration.ofDays(10)));
        Long expiredOneId = createCandidate(true, now.minus(Duration.ofDays(31)));
        Long expiredTwoId = createCandidate(true, now.minus(Duration.ofDays(45)));

        // Use batchSize=1 to prove multi-batch looping deletes all expired rows.
        ArchivedCandidateCleanupJob job = new ArchivedCandidateCleanupJob(
                candidateRepository,
                cacheManager,
                transactionTemplate,
                30,
                1,
                Clock.fixed(now, ZoneOffset.UTC)
        );

        int purged = job.purgeExpiredArchivedCandidates();

        assertThat(purged).isEqualTo(2);
        assertThat(candidateRepository.existsById(activeId)).isTrue();
        assertThat(candidateRepository.existsById(recentArchivedId)).isTrue();
        assertThat(candidateRepository.existsById(expiredOneId)).isFalse();
        assertThat(candidateRepository.existsById(expiredTwoId)).isFalse();

        // Segregated child rows must be removed via ON DELETE CASCADE.
        assertThat(whereaboutsRepository.existsById(expiredOneId)).isFalse();
        assertThat(compensationRepository.existsById(expiredOneId)).isFalse();
        assertThat(departmentHistoryRepository.findByCandidateIdOrderByStartDateDescIdDesc(expiredOneId)).isEmpty();
        assertThat(whereaboutsRepository.existsById(recentArchivedId)).isTrue();
    }

    private Long createCandidate(boolean archived, Instant archivedAt) {
        return transactionTemplate.execute(status -> {
            Department eng = departmentRepository.findByCodeIgnoreCase("ENG").orElseThrow();
            String email = "cleanup-" + UUID.randomUUID() + "@example.com";
            Candidate candidate = new Candidate(
                    "Cleanup", "Test", email, "+91-9845012345",
                    "Engineer", "Acme", new BigDecimal("3.0"),
                    CandidateStatus.NEW, eng, null, null
            );
            if (archived) {
                candidate.archive();
            }
            Candidate saved = candidateRepository.saveAndFlush(candidate);

            if (archived && archivedAt != null) {
                entityManager.createNativeQuery("UPDATE candidates SET archived_at = :ts WHERE id = :id")
                        .setParameter("ts", archivedAt)
                        .setParameter("id", saved.getId())
                        .executeUpdate();
            }

            CandidateWhereabouts wb = new CandidateWhereabouts(saved);
            wb.update("12 Test Rd", "Bengaluru", "Karnataka", "India", "560001", WorkMode.HYBRID, "Bengaluru");
            whereaboutsRepository.save(wb);

            CandidateCompensation comp = new CandidateCompensation(saved);
            comp.update(new BigDecimal("1000000.00"), new BigDecimal("1200000.00"), "INR", 30);
            compensationRepository.save(comp);

            departmentHistoryRepository.save(new CandidateDepartmentHistory(
                    saved, eng, "Engineer", LocalDate.of(2025, 1, 1), "Initial"
            ));
            return saved.getId();
        });
    }
}
