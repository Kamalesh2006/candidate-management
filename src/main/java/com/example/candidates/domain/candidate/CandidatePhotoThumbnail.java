package com.example.candidates.domain.candidate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Low-byte thumbnail generated asynchronously via Kafka from {@link CandidatePhoto}.
 * Tracks {@code sourceVersion} so out-of-order Kafka events never overwrite a newer thumbnail.
 */
@Entity
@Table(name = "candidate_photo_thumbnails")
public class CandidatePhotoThumbnail {

    @Id
    @Column(name = "candidate_id")
    private Long candidateId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "candidate_id")
    private CandidatePhoto photo;

    @Column(name = "content_type", nullable = false, length = 50)
    private String contentType;

    @Column(name = "file_size", nullable = false)
    private long fileSize;

    @Column(name = "source_version", nullable = false)
    private long sourceVersion;

    @Lob
    @Column(name = "thumbnail_data", nullable = false, columnDefinition = "MEDIUMBLOB")
    private byte[] thumbnailData;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CandidatePhotoThumbnail() {
    }

    public CandidatePhotoThumbnail(CandidatePhoto photo, String contentType, byte[] thumbnailData, long sourceVersion) {
        this.photo = photo;
        update(contentType, thumbnailData, sourceVersion);
    }

    public void update(String contentType, byte[] thumbnailData, long sourceVersion) {
        this.contentType = contentType;
        this.thumbnailData = thumbnailData;
        this.fileSize = thumbnailData.length;
        this.sourceVersion = sourceVersion;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    public Long getCandidateId() {
        return candidateId;
    }

    public String getContentType() {
        return contentType;
    }

    public long getFileSize() {
        return fileSize;
    }

    public long getSourceVersion() {
        return sourceVersion;
    }

    public byte[] getThumbnailData() {
        return thumbnailData;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CandidatePhotoThumbnail other)) {
            return false;
        }
        return candidateId != null && candidateId.equals(other.candidateId);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
