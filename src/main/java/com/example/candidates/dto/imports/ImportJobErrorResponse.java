package com.example.candidates.dto.imports;

import com.example.candidates.domain.imports.ImportJobError;

import java.time.Instant;

public record ImportJobErrorResponse(
        int rowNumber,
        String errorMessage,
        Instant createdAt
) {
    public static ImportJobErrorResponse from(ImportJobError error) {
        return new ImportJobErrorResponse(
                error.getRowNumber(),
                error.getErrorMessage(),
                error.getCreatedAt()
        );
    }
}
