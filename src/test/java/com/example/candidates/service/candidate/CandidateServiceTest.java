package com.example.candidates.service.candidate;

import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.domain.department.Department;
import com.example.candidates.domain.skill.Skill;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.dto.candidate.CandidateResponse;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.filter.CandidateSearchCriteria;
import com.example.candidates.dto.filter.FilterCondition;
import com.example.candidates.dto.filter.FilterOperator;
import com.example.candidates.dto.filter.SkillMatchMode;
import com.example.candidates.exception.domain.DuplicateResourceException;
import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.ResourceNotFoundException;
import com.example.candidates.repository.department.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.department.DepartmentRepository;
import com.example.candidates.repository.skill.SkillRepository;
import com.example.candidates.service.messaging.OutboxService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CandidateServiceTest {

    @Mock
    private CandidateRepository candidateRepository;

    @Mock
    private SkillRepository skillRepository;

    @Mock
    private DepartmentRepository departmentRepository;

    @Mock
    private CandidateDepartmentHistoryRepository departmentHistoryRepository;

    @Mock
    private OutboxService outboxService;

    private CandidateService candidateService;

    @BeforeEach
    void setUp() {
        candidateService = new CandidateService(
                candidateRepository,
                skillRepository,
                departmentRepository,
                departmentHistoryRepository,
                new NoOpCacheManager(),
                outboxService
        );
        authenticateAs("ROLE_HR");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createNormalizesEmailAssignsDepartmentAndDeduplicatesSkills() {
        Department eng = new Department("ENG", "Engineering", "Core engineering");
        CandidateRequest request = new CandidateRequest(
                "  Asha  ",
                "  Menon ",
                "  ASHA.MENON@Example.com  ",
                " +91-9000011111 ",
                " Java Developer ",
                " Acme ",
                new BigDecimal("4.5"),
                null,
                "eng",
                "https://example.com/asha.pdf",
                "Strong Spring knowledge",
                List.of("Java", "java", "  Spring Boot  ", " "),
                null
        );

        when(candidateRepository.findEmailConflictByEmail("asha.menon@example.com"))
                .thenReturn(Optional.empty());
        when(departmentRepository.findByCodeIgnoreCase("ENG"))
                .thenReturn(Optional.of(eng));
        when(skillRepository.findByNormalizedNameIn(anyCollection()))
                .thenReturn(List.of(new Skill("Java")));
        when(skillRepository.insertIgnore("Spring Boot", "spring boot"))
                .thenReturn(1);
        when(skillRepository.findByNormalizedNameInForShare(anyCollection()))
                .thenReturn(List.of(new Skill("Spring Boot")));
        when(candidateRepository.save(any(Candidate.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CandidateResponse response = candidateService.create(request);

        assertThat(response.firstName()).isEqualTo("Asha");
        assertThat(response.email()).isEqualTo("asha.menon@example.com");
        assertThat(response.status()).isEqualTo(CandidateStatus.NEW);
        assertThat(response.currentDepartment().code()).isEqualTo("ENG");
        assertThat(response.skills()).containsExactly("Java", "Spring Boot");
        verify(departmentHistoryRepository).save(any());
        verify(outboxService).enqueueCandidateEvent(CandidateEventType.CANDIDATE_CREATED, null, true);
    }

    @Test
    void createInsertsMissingSkillsInSortedOrderAndSkipsCacheClearWhenRaceLost() {
        CacheManager cacheManager = mock(CacheManager.class);

        CandidateService serviceWithCache = new CandidateService(
                candidateRepository,
                skillRepository,
                departmentRepository,
                departmentHistoryRepository,
                cacheManager,
                outboxService
        );

        CandidateRequest request = new CandidateRequest(
                "Dev", "User", "dev@example.com", null, "Engineer", "Acme",
                new BigDecimal("5.0"), CandidateStatus.NEW, null, null, null,
                List.of("Rust", "Go"), null
        );

        when(candidateRepository.findEmailConflictByEmail("dev@example.com"))
                .thenReturn(Optional.empty());
        when(skillRepository.findByNormalizedNameIn(anyCollection()))
                .thenReturn(List.of());
        // Simulate another transaction having already inserted both skills.
        when(skillRepository.insertIgnore("Go", "go")).thenReturn(0);
        when(skillRepository.insertIgnore("Rust", "rust")).thenReturn(0);
        when(skillRepository.findByNormalizedNameInForShare(anyCollection()))
                .thenReturn(List.of(new Skill("Go"), new Skill("Rust")));
        when(candidateRepository.save(any(Candidate.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CandidateResponse response = serviceWithCache.create(request);

        assertThat(response.skills()).containsExactly("Go", "Rust");
        var order = inOrder(skillRepository);
        order.verify(skillRepository).insertIgnore("Go", "go");
        order.verify(skillRepository).insertIgnore("Rust", "rust");
        order.verify(skillRepository).findByNormalizedNameInForShare(anyCollection());
        verify(cacheManager, never()).getCache(CandidateService.SKILLS_CACHE);
    }

    @Test
    void createRejectsDuplicateActiveEmail() {
        when(candidateRepository.findEmailConflictByEmail("dup@example.com"))
                .thenReturn(Optional.of(new CandidateRepository.EmailConflictView(10L, false)));

        assertThatThrownBy(() -> candidateService.create(minimalRequest("dup@example.com")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void createRejectsDuplicateArchivedEmailWithRestoreHint() {
        when(candidateRepository.findEmailConflictByEmail("old@example.com"))
                .thenReturn(Optional.of(new CandidateRepository.EmailConflictView(42L, true)));

        assertThatThrownBy(() -> candidateService.create(minimalRequest("old@example.com")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("archived")
                .hasMessageContaining("42")
                .hasMessageContaining("Restore");
    }

    @Test
    void updateRejectsEmailOwnedByAnotherCandidate() {
        when(candidateRepository.findWithSkillsById(1L))
                .thenReturn(Optional.of(sampleCandidate("one@example.com", false)));
        when(candidateRepository.existsByEmailAndIdNot("two@example.com", 1L))
                .thenReturn(true);

        assertThatThrownBy(() -> candidateService.update(1L, minimalRequest("two@example.com")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("Another candidate");
    }

    @Test
    void archiveSetsArchivedFlagAndSaves() {
        when(candidateRepository.findById(5L))
                .thenReturn(Optional.of(sampleCandidate("active@example.com", false)));

        candidateService.archive(5L);

        ArgumentCaptor<Candidate> captor = ArgumentCaptor.forClass(Candidate.class);
        verify(candidateRepository).save(captor.capture());
        assertThat(captor.getValue().isArchived()).isTrue();
        assertThat(captor.getValue().getArchivedAt()).isNotNull();
    }

    @Test
    void restoreRejectsCandidateThatIsNotArchived() {
        when(candidateRepository.findWithSkillsById(5L))
                .thenReturn(Optional.of(sampleCandidate("active@example.com", false)));

        assertThatThrownBy(() -> candidateService.restore(5L))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("not archived");
    }

    @Test
    void getByIdThrowsWhenArchivedAndIncludeArchivedIsFalse() {
        when(candidateRepository.findWithSkillsById(9L))
                .thenReturn(Optional.of(sampleCandidate("archived@example.com", true)));

        assertThatThrownBy(() -> candidateService.getById(9L, false))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void recruiterCannotFilterBySalaryOrFullAddress() {
        authenticateAs("ROLE_RECRUITER");

        CandidateSearchCriteria salaryRange = new CandidateSearchCriteria(
                null, Set.of(), null, null, null,
                new BigDecimal("1000000"), null, List.of(), SkillMatchMode.ALL, false
        );
        assertThatThrownBy(() -> candidateService.search(salaryRange, 0, 20, "updatedAt", "desc"))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("salary");

        CandidateSearchCriteria addressFilter = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null,
                List.of(), SkillMatchMode.ALL, false,
                List.of(new FilterCondition("postalCode", FilterOperator.EQ, "560001"))
        );
        assertThatThrownBy(() -> candidateService.search(addressFilter, 0, 20, "updatedAt", "desc"))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("address");
    }

    @Test
    void searchRejectsInvalidSortAndRangeParameters() {
        CandidateSearchCriteria invertedExp = new CandidateSearchCriteria(
                null, Set.of(), null,
                new BigDecimal("8"), new BigDecimal("2"),
                null, null, List.of(), SkillMatchMode.ALL, false
        );
        assertThatThrownBy(() -> candidateService.search(invertedExp, 0, 20, "updatedAt", "desc"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("experience");

        CandidateSearchCriteria empty = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null, List.of(), SkillMatchMode.ALL, false
        );
        assertThatThrownBy(() -> candidateService.search(empty, 0, 20, "expectedSalary", "desc"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("Invalid sort field");

        assertThatThrownBy(() -> candidateService.search(empty, 501, 20, "updatedAt", "desc"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("cursor");
    }

    @Test
    void updateStatusRejectsStaleExpectedVersion() {
        when(candidateRepository.findWithSkillsById(1L))
                .thenReturn(Optional.of(sampleCandidate("ver@example.com", false)));

        assertThatThrownBy(() -> candidateService.updateStatus(1L, CandidateStatus.INTERVIEW, 99L))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void parseFilterByParamsPreservesColonsInTimestamps() {
        var parsed = candidateService.parseFilterByParams(new String[]{
                "updatedAt:>=:2026-12-01T00:00:00Z",
                "previousDepartment:in:ENG,PLATFORM"
        });

        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0).value()).isEqualTo("2026-12-01T00:00:00Z");
        assertThat(parsed.get(1).value()).isEqualTo("ENG,PLATFORM");
    }

    @Test
    void parseFilterByParamsSupportsJsonArrayAndFilterByAlias() {
        var parsed = candidateService.parseFilterByParams(new String[]{
                "[{\"filterBy\":\"Department\",\"operation\":\"IN\",\"value\":[\"ENG\",\"PLATFORM\"]},"
                        + "{\"columnName\":\"status\",\"operation\":\"=\",\"value\":\"INTERVIEW\"}]"
        });

        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0).columnName()).isEqualTo("Department");
        assertThat(parsed.get(0).operation()).isEqualTo(FilterOperator.IN);
        assertThat(parsed.get(1).columnName()).isEqualTo("status");
        assertThat(parsed.get(1).operation()).isEqualTo(FilterOperator.EQ);

        assertThatThrownBy(() -> candidateService.parseFilterByParams(new String[]{"[{broken json"}))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("Invalid JSON array");
    }

    private void authenticateAs(String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user", "pw", List.of(new SimpleGrantedAuthority(role)))
        );
    }

    private Candidate sampleCandidate(String email, boolean archived) {
        Candidate candidate = new Candidate(
                "Test", "User", email, null, "Engineer", "Corp",
                new BigDecimal("3.0"), CandidateStatus.NEW, null, null, null
        );
        if (archived) {
            candidate.archive();
        }
        return candidate;
    }

    private CandidateRequest minimalRequest(String email) {
        return new CandidateRequest(
                "Test", "User", email, null, "Engineer", "Corp",
                new BigDecimal("3.0"), CandidateStatus.NEW, null, null, null, List.of("Java"), null
        );
    }
}
