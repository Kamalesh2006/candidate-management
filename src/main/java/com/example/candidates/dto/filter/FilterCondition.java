package com.example.candidates.dto.filter;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A single structured filter condition: (columnName, operation, value).
 * Accepts "columnName", "filterBy", "column", or "field" as the JSON key for ergonomics.
 * For IN, value may be a JSON array (e.g. ["ENG", "PLATFORM"]) or a comma-separated string.
 */
public record FilterCondition(
        @JsonAlias({"filterBy", "column", "field"})
        @NotBlank(message = "columnName (or filterBy) is required")
        @Size(max = 64, message = "columnName must be at most 64 characters")
        String columnName,

        @NotNull(message = "operation is required")
        FilterOperator operation,

        @NotNull(message = "value is required")
        Object value
) {
}
