package com.example.candidates.dto.candidate;

import java.util.List;

/**
 * Outcome of a bulk archive/restore. {@code skipped} lists ids that do not exist or were
 * already in the target state, so the client can report partial success without N round trips.
 */
public record CandidateBulkActionResponse(
        List<Long> succeeded,
        List<Long> skipped
) {
}
