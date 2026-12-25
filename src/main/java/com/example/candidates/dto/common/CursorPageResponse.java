package com.example.candidates.dto.common;

import java.util.List;

/**
 * Response envelope for O(log N) keyset (cursor) pagination.
 * Prefer this over offset pagination when scanning deep into large datasets.
 */
public record CursorPageResponse<T>(
        List<T> items,
        int size,
        String nextCursor,
        boolean hasMore
) {
}
