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
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * Vertically segregated 1:1 profile photo table storing image bytes in MySQL.
 * Kept without an inverse @OneToOne on Candidate so list/search queries never load BLOB data.
 */
@Entity
@Table(name = "candidate_photos")
public class CandidatePhoto {

    @Id
    @Column(name = "candidate_id")
    private Long candidateId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "candidate_id")
    private Candidate candidate;

    @Column(name = "content_type", nullable = false, length = 50)
    private String contentType;

    @Column(name = "file_size", nullable = false)
    private long fileSize;

    @Lob
    @Column(name = "photo_data", nullable = false, columnDefinition = "MEDIUMBLOB")
    private byte[] photoData;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected CandidatePhoto() {
    }

    public CandidatePhoto(Candidate candidate, String contentType, byte[] photoData) {
        this.candidateId = candidate.getId();
        this.candidate = candidate;
        update(contentType, photoData);
    }

    public void update(String contentType, byte[] photoData) {
        this.contentType = contentType;
        this.photoData = photoData;
        this.fileSize = photoData.length;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    public Long getCandidateId() {
        return candidateId;
    }

    public Candidate getCandidate() {
        return candidate;
    }

    public String getContentType() {
        return contentType;
    }

    public long getFileSize() {
        return fileSize;
    }

    public byte[] getPhotoData() {
        return photoData;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CandidatePhoto other)) {
            return false;
        }
        return candidateId != null && candidateId.equals(other.candidateId);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
