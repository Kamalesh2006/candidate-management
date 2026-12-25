package com.example.candidates.dto;

import com.example.candidates.domain.CandidateStatus;
import jakarta.validation.constraints.NotNull;

public record CandidateStatusUpdateRequest(
        @NotNull(message = "Status is required")
        CandidateStatus status,
        Long expectedVersion
) {
}
