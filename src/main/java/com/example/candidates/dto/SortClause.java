package com.example.candidates.dto;

import jakarta.validation.constraints.NotBlank;

public record SortClause(
        @NotBlank(message = "Sort field is required")
        String field,
        String direction
) {
}
