package com.example.candidates.dto.candidate;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;

public record CandidateCompensationRequest(
        @DecimalMin(value = "0.0", message = "Current salary cannot be negative")
        @DecimalMax(value = "9999999999.99", message = "Current salary exceeds maximum allowed amount")
        @Digits(integer = 10, fraction = 2, message = "Current salary must have at most 10 integer digits and 2 decimal places")
        BigDecimal currentSalary,

        @DecimalMin(value = "0.0", message = "Expected salary cannot be negative")
        @DecimalMax(value = "9999999999.99", message = "Expected salary exceeds maximum allowed amount")
        @Digits(integer = 10, fraction = 2, message = "Expected salary must have at most 10 integer digits and 2 decimal places")
        BigDecimal expectedSalary,

        @Pattern(regexp = "^[A-Za-z]{3}$", message = "Currency must be a 3-letter ISO code (e.g. INR, USD)")
        String currency,

        @Min(value = 0, message = "Notice period cannot be negative")
        @Max(value = 365, message = "Notice period cannot exceed 365 days")
        Integer noticePeriodDays
) {
}
