package com.example.candidates.dto.candidate;

import com.example.candidates.domain.candidate.WorkMode;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CandidateWhereaboutsRequest(
        @Size(max = 255, message = "Address line must be at most 255 characters")
        @Pattern(regexp = "^[^\\x00-\\x1F\\x7F]*$", message = "Address line must not contain control characters")
        String addressLine,

        @Size(max = 100, message = "City must be at most 100 characters")
        @Pattern(
                regexp = "^(\\s*\\p{L}[\\p{L}\\s'’.,-]*\\s*)?$",
                message = "City must start with a letter and contain only letters, spaces, and basic punctuation"
        )
        String city,

        @Size(max = 100, message = "State must be at most 100 characters")
        @Pattern(
                regexp = "^(\\s*\\p{L}[\\p{L}\\s'’.,-]*\\s*)?$",
                message = "State must start with a letter and contain only letters, spaces, and basic punctuation"
        )
        String state,

        @Size(max = 100, message = "Country must be at most 100 characters")
        @Pattern(
                regexp = "^(\\s*\\p{L}[\\p{L}\\s'’.,-]*\\s*)?$",
                message = "Country must start with a letter and contain only letters, spaces, and basic punctuation"
        )
        String country,

        @Size(max = 20, message = "Postal code must be at most 20 characters")
        @Pattern(
                regexp = "^([A-Za-z0-9\\s-]{3,20})?$",
                message = "Postal code must be 3 to 20 alphanumeric characters (spaces/hyphens allowed)"
        )
        String postalCode,

        WorkMode workMode,

        @Size(max = 150, message = "Preferred location must be at most 150 characters")
        @Pattern(
                regexp = "^(\\s*\\p{L}[\\p{L}\\s'’.,-]*\\s*)?$",
                message = "Preferred location must start with a letter and contain only letters, spaces, and basic punctuation"
        )
        String preferredLocation
) {
}
