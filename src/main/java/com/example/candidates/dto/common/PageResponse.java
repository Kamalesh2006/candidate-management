package com.example.candidates.dto.common;

import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

/**
 * Unified pagination response for both offset mode and O(log N) cursor (keyset) mode.
 * In cursor mode, page/totalElements/totalPages are null because COUNT(*) is intentionally skipped.
 */
public record PageResponse<T>(
        List<T> items,
        Integer page,
        int size,
        Long totalElements,
        Integer totalPages,
        boolean first,
        boolean last,
        String nextCursor,
        boolean hasMore
) {
    public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> mapper) {
        return from(page, mapper, null);
    }

    public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> mapper, String nextCursor) {
        List<T> mapped = page.getContent().stream().map(mapper).toList();
        return new PageResponse<>(
                mapped,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast(),
                nextCursor,
                !page.isLast()
        );
    }

    public static <T> PageResponse<T> fromCursor(
            List<T> items,
            int size,
            String nextCursor,
            boolean hasMore,
            boolean isFirstPage
    ) {
        return new PageResponse<>(
                items,
                null,
                size,
                null,
                null,
                isFirstPage,
                !hasMore,
                nextCursor,
                hasMore
        );
    }
}
