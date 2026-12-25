package com.example.candidates.dto.candidate;

import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.validation.phone.ValidPhone;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * Core candidate profile payload. Whereabouts and compensation are managed through
 * their dedicated role-restricted sub-resource endpoints (/whereabouts, /compensation).
 */
public record CandidateRequest(
        @NotBlank(message = "First name is required")
        @Size(min = 1, max = 100, message = "First name must be between 1 and 100 characters")
        @Pattern(
                regexp = "^\\s*\\p{L}[\\p{L}\\s'’.-]*\\s*$",
                message = "First name must start with a letter and contain only letters, spaces, apostrophes, hyphens, or periods"
        )
        String firstName,

        @NotBlank(message = "Last name is required")
        @Size(min = 1, max = 100, message = "Last name must be between 1 and 100 characters")
        @Pattern(
                regexp = "^\\s*\\p{L}[\\p{L}\\s'’.-]*\\s*$",
                message = "Last name must start with a letter and contain only letters, spaces, apostrophes, hyphens, or periods"
        )
        String lastName,

        @NotBlank(message = "Email is required")
        @Email(message = "Email must be a valid email address")
        @Size(min = 5, max = 255, message = "Email must be between 5 and 255 characters")
        String email,

        @Size(max = 30, message = "Phone must be at most 30 characters")
        @ValidPhone
        String phone,

        @Size(max = 150, message = "Current title must be at most 150 characters")
        String currentTitle,

        @Size(max = 150, message = "Current company must be at most 150 characters")
        String currentCompany,

        @NotNull(message = "Years of experience is required")
        @DecimalMin(value = "0.0", message = "Years of experience cannot be negative")
        @DecimalMax(value = "80.0", message = "Years of experience cannot exceed 80")
        @Digits(integer = 2, fraction = 1, message = "Years of experience must have at most 2 integer digits and 1 decimal place")
        BigDecimal yearsExperience,

        CandidateStatus status,

        @Size(max = 32, message = "Department code must be at most 32 characters")
        @Pattern(
                regexp = "^([A-Za-z0-9_-]{2,32})?$",
                message = "Department code must be 2 to 32 characters (letters, digits, hyphens, underscores)"
        )
        String currentDepartmentCode,

        @Size(max = 500, message = "Resume URL must be at most 500 characters")
        @Pattern(
                regexp = "^(https?://.+)?$",
                message = "Resume URL must start with http:// or https://"
        )
        String resumeUrl,

        @Size(max = 5000, message = "Notes must be at most 5000 characters")
        String notes,

        @Size(max = 30, message = "A candidate may have at most 30 skills")
        List<@NotBlank(message = "Skill name must not be blank") @Size(max = 80, message = "Skill name must be at most 80 characters") String> skills,

        @PositiveOrZero(message = "expectedVersion cannot be negative")
        Long expectedVersion
) {
}
