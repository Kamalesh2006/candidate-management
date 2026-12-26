package com.example.candidates.dto.candidate;

import com.example.candidates.dto.department.DepartmentResponse;

import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.domain.skill.Skill;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Core candidate response safe for all authenticated roles.
 * Compensation and full whereabouts are intentionally excluded here and exposed
 * only through role-restricted sub-resource endpoints.
 */
public record CandidateResponse(
        Long id,
        String firstName,
        String lastName,
        String email,
        String phone,
        String currentTitle,
        String currentCompany,
        BigDecimal yearsExperience,
        CandidateStatus status,
        DepartmentResponse currentDepartment,
        String resumeUrl,
        String notes,
        List<String> skills,
        boolean hasPhoto,
        boolean archived,
        Instant archivedAt,
        Instant createdAt,
        Instant updatedAt,
        Long version
) {
    public static CandidateResponse from(Candidate candidate) {
        List<String> skillNames = candidate.getSkills().stream()
                .map(Skill::getName)
                .sorted(Comparator.comparing(String::toLowerCase))
                .toList();

        return new CandidateResponse(
                candidate.getId(),
                candidate.getFirstName(),
                candidate.getLastName(),
                candidate.getEmail(),
                candidate.getPhone(),
                candidate.getCurrentTitle(),
                candidate.getCurrentCompany(),
                candidate.getYearsExperience(),
                candidate.getStatus(),
                DepartmentResponse.from(candidate.getCurrentDepartment()),
                candidate.getResumeUrl(),
                candidate.getNotes(),
                skillNames,
                candidate.hasPhoto(),
                candidate.isArchived(),
                candidate.getArchivedAt(),
                candidate.getCreatedAt(),
                candidate.getUpdatedAt(),
                candidate.getVersion()
        );
    }
}
