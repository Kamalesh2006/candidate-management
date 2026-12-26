package com.example.candidates.service.search;

import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.domain.candidate.CandidateWhereabouts;
import com.example.candidates.domain.candidate.WorkMode;
import com.example.candidates.domain.department.CandidateDepartmentHistory;
import com.example.candidates.domain.department.Department;
import com.example.candidates.domain.search.CandidateSearchDocument;
import com.example.candidates.domain.skill.Skill;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.candidate.CandidateWhereaboutsRepository;
import com.example.candidates.repository.department.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.search.CandidateSearchRepository;
import com.example.candidates.service.messaging.CandidateSearchIndexingConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CandidateSearchIndexServiceTest {

    @Mock
    private CandidateRepository candidateRepository;

    @Mock
    private CandidateWhereaboutsRepository whereaboutsRepository;

    @Mock
    private CandidateDepartmentHistoryRepository departmentHistoryRepository;

    @Mock
    private CandidateSearchRepository searchRepository;

    private CandidateSearchIndexService indexService;

    @BeforeEach
    void setUp() {
        indexService = new CandidateSearchIndexService(
                candidateRepository,
                whereaboutsRepository,
                departmentHistoryRepository,
                searchRepository
        );
    }

    @Test
    void indexCandidateMapsFlattenedRbacSafeDocument() {
        Department eng = new Department("ENG", "Engineering", "Core eng");
        Department platform = new Department("PLATFORM", "Platform", "Cloud");
        Candidate candidate = new Candidate(
                "Ananya", "Rao", "ananya.rao@example.com", "+91-9845012345",
                "Senior Engineer", "FinCore", new BigDecimal("6.5"),
                CandidateStatus.INTERVIEW, eng, "https://example.com/cv.pdf", "private notes"
        );
        candidate.replaceSkills(Set.of(new Skill("Spring Boot"), new Skill("Java")));

        CandidateWhereabouts whereabouts = new CandidateWhereabouts(candidate);
        whereabouts.update("42 Secret St", "Bengaluru", "KA", "India", "560001", WorkMode.HYBRID, "Bengaluru");

        CandidateDepartmentHistory oldRole = new CandidateDepartmentHistory(
                candidate, platform, "SWE", LocalDate.of(2022, 1, 1), "Prior team"
        );
        oldRole.closeOn(LocalDate.of(2024, 12, 31));
        CandidateDepartmentHistory currentRole = new CandidateDepartmentHistory(
                candidate, eng, "Senior Engineer", LocalDate.of(2025, 1, 1), "Current team"
        );

        when(candidateRepository.findWithSkillsById(null)).thenReturn(Optional.of(candidate));
        when(whereaboutsRepository.findById(null)).thenReturn(Optional.of(whereabouts));
        when(departmentHistoryRepository.findByCandidateIdOrderByStartDateDescIdDesc(null))
                .thenReturn(List.of(currentRole, oldRole));

        indexService.indexCandidate(null);

        ArgumentCaptor<CandidateSearchDocument> captor = ArgumentCaptor.forClass(CandidateSearchDocument.class);
        verify(searchRepository).save(captor.capture());

        CandidateSearchDocument doc = captor.getValue();
        assertThat(doc.fullName()).isEqualTo("Ananya Rao");
        assertThat(doc.email()).isEqualTo("ananya.rao@example.com");
        assertThat(doc.yearsExperience()).isEqualTo(6.5);
        assertThat(doc.status()).isEqualTo("INTERVIEW");
        assertThat(doc.currentDepartmentCode()).isEqualTo("ENG");
        assertThat(doc.previousDepartmentCodes()).containsExactly("PLATFORM");
        assertThat(doc.skills()).containsExactly("java", "spring boot");
        assertThat(doc.city()).isEqualTo("Bengaluru");
        assertThat(doc.country()).isEqualTo("India");
        assertThat(doc.workMode()).isEqualTo("HYBRID");
        assertThat(doc.archived()).isFalse();
    }

    @Test
    void indexCandidateDeletesDocumentWhenArchivedOrMissing() {
        Candidate archived = new Candidate(
                "Old", "User", "old@example.com", null, "Eng", "Co",
                new BigDecimal("2.0"), CandidateStatus.REJECTED, null, null, null
        );
        archived.archive();

        when(candidateRepository.findWithSkillsById(10L)).thenReturn(Optional.of(archived));
        indexService.indexCandidate(10L);
        verify(searchRepository).deleteById(10L);

        when(candidateRepository.findWithSkillsById(99L)).thenReturn(Optional.empty());
        indexService.indexCandidate(99L);
        verify(searchRepository).deleteById(99L);
    }

    @Test
    void kafkaConsumerRoutesArchiveToDeleteAndOtherEventsToIndex() {
        CandidateSearchIndexingConsumer consumer = new CandidateSearchIndexingConsumer(indexService);
        Candidate archived = new Candidate(
                "Old", "User", "old@example.com", null, "Eng", "Co",
                new BigDecimal("2.0"), CandidateStatus.REJECTED, null, null, null
        );
        archived.archive();
        when(candidateRepository.findWithSkillsById(7L)).thenReturn(Optional.empty());

        consumer.onCandidateEvent(new CandidateLifecycleEvent(
                "evt-1", CandidateEventType.CANDIDATE_CREATED, 7L, Instant.now(), "req-1"
        ));
        verify(searchRepository).deleteById(7L);

        consumer.onCandidateEvent(new CandidateLifecycleEvent(
                "evt-2", CandidateEventType.CANDIDATE_ARCHIVED, 8L, Instant.now(), "req-2"
        ));
        verify(searchRepository).deleteById(8L);
    }
}
