package com.example.candidates.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record DepartmentTransferRequest(
        @NotBlank(message = "Target departmentCode is required")
        @Size(max = 32, message = "Department code must be at most 32 characters")
        String departmentCode,

        @Size(max = 150, message = "Role title must be at most 150 characters")
        String roleTitle,

        LocalDate effectiveDate,

        @Size(max = 500, message = "Notes must be at most 500 characters")
        String notes
) {
}
