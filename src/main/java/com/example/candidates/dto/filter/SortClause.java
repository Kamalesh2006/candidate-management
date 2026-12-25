package com.example.candidates.dto.filter;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SortClause(
        @NotBlank(message = "Sort field is required")
        @Size(max = 64, message = "Sort field must be at most 64 characters")
        String field,

        @Pattern(regexp = "^(?i)(asc|desc)?$", message = "Sort direction must be 'asc' or 'desc'")
        String direction
) {
}
