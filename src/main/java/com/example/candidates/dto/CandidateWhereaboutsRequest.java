package com.example.candidates.dto;

import com.example.candidates.domain.WorkMode;
import jakarta.validation.constraints.Size;

public record CandidateWhereaboutsRequest(
        @Size(max = 255, message = "Address line must be at most 255 characters")
        String addressLine,

        @Size(max = 100, message = "City must be at most 100 characters")
        String city,

        @Size(max = 100, message = "State must be at most 100 characters")
        String state,

        @Size(max = 100, message = "Country must be at most 100 characters")
        String country,

        @Size(max = 20, message = "Postal code must be at most 20 characters")
        String postalCode,

        WorkMode workMode,

        @Size(max = 150, message = "Preferred location must be at most 150 characters")
        String preferredLocation
) {
}
