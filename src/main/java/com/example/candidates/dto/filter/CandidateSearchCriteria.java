package com.example.candidates.dto.filter;

import com.example.candidates.domain.candidate.CandidateStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

public record CandidateSearchCriteria(
        String query,
        Set<CandidateStatus> statuses,
        String location,
        BigDecimal minExperience,
        BigDecimal maxExperience,
        BigDecimal minSalary,
        BigDecimal maxSalary,
        List<String> skills,
        SkillMatchMode skillMatchMode,
        boolean includeArchived,
        List<FilterCondition> dynamicFilters
) {
    public CandidateSearchCriteria(
            String query,
            Set<CandidateStatus> statuses,
            String location,
            BigDecimal minExperience,
            BigDecimal maxExperience,
            BigDecimal minSalary,
            BigDecimal maxSalary,
            List<String> skills,
            SkillMatchMode skillMatchMode,
            boolean includeArchived
    ) {
        this(
                query,
                statuses,
                location,
                minExperience,
                maxExperience,
                minSalary,
                maxSalary,
                skills,
                skillMatchMode,
                includeArchived,
                List.of()
        );
    }
}
