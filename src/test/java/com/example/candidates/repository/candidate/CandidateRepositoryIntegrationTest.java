package com.example.candidates.repository.candidate;

import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.dto.filter.CandidateSearchCriteria;
import com.example.candidates.dto.filter.FilterCondition;
import com.example.candidates.dto.filter.FilterOperator;
import com.example.candidates.dto.filter.SkillMatchMode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.example.candidates.repository.filter.CandidateSpecifications;
import com.example.candidates.repository.skill.SkillRepository;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class CandidateRepositoryIntegrationTest {

    @Autowired
    private CandidateRepository candidateRepository;

    @Autowired
    private SkillRepository skillRepository;

    @Test
    void defaultSearchExcludesArchivedSeedCandidate() {
        CandidateSearchCriteria activeOnly = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null, List.of(), SkillMatchMode.ALL, false
        );
        CandidateSearchCriteria withArchived = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null, List.of(), SkillMatchMode.ALL, true
        );

        assertThat(candidateRepository.findAll(CandidateSpecifications.matching(activeOnly))).hasSize(7);
        assertThat(candidateRepository.findAll(CandidateSpecifications.matching(withArchived))).hasSize(8);
    }

    @Test
    void keywordSearchMatchesSkillsCompanyAndEscapesWildcards() {
        CandidateSearchCriteria bySkill = new CandidateSearchCriteria(
                "kubernetes", Set.of(), null, null, null, null, null, List.of(), SkillMatchMode.ALL, false
        );
        assertThat(candidateRepository.findAll(CandidateSpecifications.matching(bySkill)))
                .extracting(Candidate::getEmail)
                .containsExactlyInAnyOrder("karthik.s@example.com", "sneha.kulkarni@example.com");

        CandidateSearchCriteria percent = new CandidateSearchCriteria(
                "%", Set.of(), null, null, null, null, null, List.of(), SkillMatchMode.ALL, false
        );
        assertThat(candidateRepository.findAll(CandidateSpecifications.matching(percent))).isEmpty();
    }

    @Test
    void filterByCurrentAndPreviousDepartmentWorksViaSubqueries() {
        CandidateSearchCriteria previousPlatform = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null,
                List.of(), SkillMatchMode.ALL, false,
                List.of(new FilterCondition("previousDepartment", FilterOperator.EQ, "PLATFORM"))
        );
        assertThat(candidateRepository.findAll(CandidateSpecifications.matching(previousPlatform)))
                .extracting(Candidate::getEmail)
                .containsExactly("ananya.rao@example.com");

        CandidateSearchCriteria currentEng = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null,
                List.of(), SkillMatchMode.ALL, false,
                List.of(new FilterCondition("currentDepartment", FilterOperator.EQ, "ENG"))
        );
        assertThat(candidateRepository.findAll(CandidateSpecifications.matching(currentEng)))
                .extracting(Candidate::getEmail)
                .containsExactlyInAnyOrder("ananya.rao@example.com", "rohan.mehta@example.com", "vikram.desai@example.com");
    }

    @Test
    void multiCriteriaFilterCombinesWhereaboutsCompensationAndSkills() {
        CandidateSearchCriteria criteria = new CandidateSearchCriteria(
                null,
                Set.of(CandidateStatus.INTERVIEW, CandidateStatus.OFFERED),
                "bengaluru",
                new BigDecimal("4.5"),
                new BigDecimal("7.0"),
                new BigDecimal("2000000"),
                new BigDecimal("3000000"),
                List.of("Java", "Spring Boot"),
                SkillMatchMode.ALL,
                false
        );

        assertThat(candidateRepository.findAll(CandidateSpecifications.matching(criteria)))
                .extracting(Candidate::getEmail)
                .containsExactlyInAnyOrder("ananya.rao@example.com", "priya.nair@example.com");
    }

    @Test
    void skillMatchAnySupportsDistinctPagination() {
        CandidateSearchCriteria anyMode = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null,
                List.of("Docker", "React"), SkillMatchMode.ANY, false
        );

        Page<Candidate> firstPage = candidateRepository.findAll(
                CandidateSpecifications.matching(anyMode),
                PageRequest.of(0, 2, Sort.by(Sort.Direction.ASC, "lastName"))
        );
        assertThat(firstPage.getTotalElements()).isEqualTo(4);
        assertThat(firstPage.getTotalPages()).isEqualTo(2);
        assertThat(firstPage.getContent()).hasSize(2);
    }

    @Test
    void databaseRejectsDuplicateEmailConstraint() {
        Candidate duplicate = new Candidate(
                "Duplicate", "Person", "ananya.rao@example.com", null,
                "Engineer", "TestCorp", new BigDecimal("2.0"),
                CandidateStatus.NEW, null, null, null
        );

        assertThatThrownBy(() -> candidateRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void emailConflictProjectionAndExistsUseExactEmail() {
        var active = candidateRepository.findEmailConflictByEmail("ananya.rao@example.com");
        assertThat(active).isPresent();
        assertThat(active.get().archived()).isFalse();

        var archived = candidateRepository.findEmailConflictByEmail("arjun.verma@example.com");
        assertThat(archived).isPresent();
        assertThat(archived.get().archived()).isTrue();

        assertThat(candidateRepository.findEmailConflictByEmail("missing@example.com")).isEmpty();

        assertThat(candidateRepository.existsByEmailAndIdNot("ananya.rao@example.com", active.get().id())).isFalse();
        assertThat(candidateRepository.existsByEmailAndIdNot("ananya.rao@example.com", archived.get().id())).isTrue();
    }

    @Test
    void skillInsertIgnoreIsIdempotentAndReadableForShare() {
        assertThat(skillRepository.insertIgnore("Zig", "zig")).isEqualTo(1);
        assertThat(skillRepository.insertIgnore("Zig", "zig")).isEqualTo(0);

        var loaded = skillRepository.findByNormalizedNameInForShare(List.of("zig"));
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).getNormalizedName()).isEqualTo("zig");
    }
}
