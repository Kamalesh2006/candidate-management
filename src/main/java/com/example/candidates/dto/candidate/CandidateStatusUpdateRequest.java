package com.example.candidates.dto.candidate;

import com.example.candidates.domain.candidate.CandidateStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record CandidateStatusUpdateRequest(
        @NotNull(message = "Status is required")
        CandidateStatus status,

        @PositiveOrZero(message = "expectedVersion cannot be negative")
        Long expectedVersion
) {
}
