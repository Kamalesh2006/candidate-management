package com.example.candidates.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Structured request payload for POST /api/v1/candidates/search supporting
 * keyword search, dynamic filterBy conditions, multi-field sorting, and pagination.
 */
public record CandidateSearchRequest(
        @Size(max = 100, message = "Search text must be at most 100 characters")
        String search,

        @Valid
        @Size(max = 15, message = "At most 15 filters may be supplied per request")
        List<FilterCondition> filterBy,

        Boolean includeArchived,
        Integer page,
        Integer size,

        @Valid
        @Size(max = 3, message = "At most 3 sort clauses may be supplied per request")
        List<SortClause> sort
) {
}
