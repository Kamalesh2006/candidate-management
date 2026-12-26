package com.example.candidates.dto.candidate;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CandidateBulkActionRequest(
        @NotEmpty(message = "ids must contain at least one candidate id")
        @Size(max = 100, message = "ids cannot contain more than 100 candidate ids")
        List<@NotNull(message = "ids cannot contain null") @Positive(message = "ids must be positive") Long> ids
) {
}
