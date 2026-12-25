package com.example.candidates.dto.candidate;

import com.example.candidates.domain.candidate.CandidateWhereabouts;
import com.example.candidates.domain.candidate.WorkMode;

import java.time.Instant;

public record CandidateWhereaboutsResponse(
        Long candidateId,
        String addressLine,
        String city,
        String state,
        String country,
        String postalCode,
        WorkMode workMode,
        String preferredLocation,
        boolean fullAddressRedacted,
        Instant updatedAt
) {
    public static CandidateWhereaboutsResponse from(CandidateWhereabouts entity, boolean includeFullAddress) {
        return new CandidateWhereaboutsResponse(
                entity.getCandidateId(),
                includeFullAddress ? entity.getAddressLine() : null,
                entity.getCity(),
                includeFullAddress ? entity.getState() : null,
                entity.getCountry(),
                includeFullAddress ? entity.getPostalCode() : null,
                entity.getWorkMode(),
                entity.getPreferredLocation(),
                !includeFullAddress,
                entity.getUpdatedAt()
        );
    }
}
