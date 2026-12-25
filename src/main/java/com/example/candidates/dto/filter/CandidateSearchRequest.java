package com.example.candidates.dto.filter;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Structured request payload for POST /api/v1/candidates/search supporting
 * keyword search, dynamic filterBy conditions, sorting, offset pagination, and cursor pagination.
 */
public record CandidateSearchRequest(
        @Size(max = 100, message = "Search text must be at most 100 characters")
        String search,

        @Valid
        @Size(max = 15, message = "At most 15 filters may be supplied per request")
        List<FilterCondition> filterBy,

        Boolean includeArchived,

        @Min(value = 0, message = "Page index must be 0 or greater")
        @Max(value = 10000, message = "Page index exceeds maximum offset limit")
        Integer page,

        @Min(value = 1, message = "Page size must be at least 1")
        @Max(value = 100, message = "Page size must be at most 100")
        Integer size,

        @Valid
        @Size(max = 3, message = "At most 3 sort clauses may be supplied per request")
        List<SortClause> sort,

        @Size(max = 512, message = "Cursor exceeds maximum length")
        String cursor
) {
}
