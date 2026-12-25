package com.example.candidates.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * A single structured filter condition: (columnName, operation, value).
 * For IN, value may be a JSON array (POST /search) or a comma-separated string (GET ?filterBy=...).
 */
public record FilterCondition(
        @NotBlank(message = "columnName is required")
        String columnName,

        @NotNull(message = "operation is required")
        FilterOperator operation,

        @NotNull(message = "value is required")
        Object value
) {
}
