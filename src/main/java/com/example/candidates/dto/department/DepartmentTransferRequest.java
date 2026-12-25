package com.example.candidates.dto.department;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record DepartmentTransferRequest(
        @NotBlank(message = "Target departmentCode is required")
        @Size(min = 2, max = 32, message = "Department code must be between 2 and 32 characters")
        @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "Department code may contain only letters, digits, hyphens, and underscores")
        String departmentCode,

        @Size(max = 150, message = "Role title must be at most 150 characters")
        String roleTitle,

        LocalDate effectiveDate,

        @Size(max = 500, message = "Notes must be at most 500 characters")
        String notes
) {
}
