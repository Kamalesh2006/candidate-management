package com.example.candidates.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record DepartmentRequest(
        @NotBlank(message = "Department code is required")
        @Size(max = 32, message = "Department code must be at most 32 characters")
        @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "Department code may contain only letters, digits, hyphens, and underscores")
        String code,

        @NotBlank(message = "Department name is required")
        @Size(max = 120, message = "Department name must be at most 120 characters")
        String name,

        @Size(max = 300, message = "Description must be at most 300 characters")
        String description
) {
}
