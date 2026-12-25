package com.example.candidates.domain.candidate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Vertically segregated 1:1 whereabouts table. Kept without an inverse @OneToOne on Candidate
 * so normal candidate list queries never touch residential address columns.
 */
@Entity
@Table(name = "candidate_whereabouts")
public class CandidateWhereabouts {

    @Id
    @Column(name = "candidate_id")
    private Long candidateId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "candidate_id")
    private Candidate candidate;

    @Column(name = "address_line", length = 255)
    private String addressLine;

    @Column(name = "city", length = 100)
    private String city;

    @Column(name = "state", length = 100)
    private String state;

    @Column(name = "country", length = 100)
    private String country;

    @Column(name = "postal_code", length = 20)
    private String postalCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "work_mode", nullable = false, length = 20)
    private WorkMode workMode = WorkMode.HYBRID;

    @Column(name = "preferred_location", length = 150)
    private String preferredLocation;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CandidateWhereabouts() {
    }

    public CandidateWhereabouts(Candidate candidate) {
        this.candidate = candidate;
        // Leave candidateId null so Spring Data JPA calls persist(); @MapsId assigns it from candidate.
    }

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    public void update(
            String addressLine,
            String city,
            String state,
            String country,
            String postalCode,
            WorkMode workMode,
            String preferredLocation
    ) {
        this.addressLine = addressLine;
        this.city = city;
        this.state = state;
        this.country = country;
        this.postalCode = postalCode;
        this.workMode = workMode != null ? workMode : WorkMode.HYBRID;
        this.preferredLocation = preferredLocation;
    }

    public Long getCandidateId() {
        return candidateId;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public String getCity() {
        return city;
    }

    public String getState() {
        return state;
    }

    public String getCountry() {
        return country;
    }

    public String getPostalCode() {
        return postalCode;
    }

    public WorkMode getWorkMode() {
        return workMode;
    }

    public String getPreferredLocation() {
        return preferredLocation;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
