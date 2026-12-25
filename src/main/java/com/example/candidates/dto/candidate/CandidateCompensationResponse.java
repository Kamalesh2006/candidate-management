package com.example.candidates.dto.candidate;

import com.example.candidates.domain.candidate.CandidateCompensation;

import java.math.BigDecimal;
import java.time.Instant;

public record CandidateCompensationResponse(
        Long candidateId,
        BigDecimal currentSalary,
        BigDecimal expectedSalary,
        String currency,
        Integer noticePeriodDays,
        Instant updatedAt
) {
    public static CandidateCompensationResponse from(CandidateCompensation entity) {
        return new CandidateCompensationResponse(
                entity.getCandidateId(),
                entity.getCurrentSalary(),
                entity.getExpectedSalary(),
                entity.getCurrency(),
                entity.getNoticePeriodDays(),
                entity.getUpdatedAt()
        );
    }
}
