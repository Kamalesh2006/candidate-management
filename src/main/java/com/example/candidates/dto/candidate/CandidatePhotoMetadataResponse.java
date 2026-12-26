package com.example.candidates.dto.candidate;

import com.example.candidates.domain.candidate.CandidatePhoto;

import java.time.Instant;

/**
 * Lightweight metadata returned after uploading a candidate profile photo.
 */
public record CandidatePhotoMetadataResponse(
        Long candidateId,
        String contentType,
        long fileSize,
        Instant updatedAt
) {
    public static CandidatePhotoMetadataResponse from(CandidatePhoto photo) {
        return new CandidatePhotoMetadataResponse(
                photo.getCandidateId(),
                photo.getContentType(),
                photo.getFileSize(),
                photo.getUpdatedAt()
        );
    }
}
