package com.example.candidates.domain.candidate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Vertically segregated 1:1 compensation table restricted to HR and ADMIN roles.
 * Kept without an inverse @OneToOne on Candidate so general queries never load salary data.
 */
@Entity
@Table(name = "candidate_compensation")
public class CandidateCompensation {

    @Id
    @Column(name = "candidate_id")
    private Long candidateId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "candidate_id")
    private Candidate candidate;

    @Column(name = "current_salary", precision = 12, scale = 2)
    private BigDecimal currentSalary;

    @Column(name = "expected_salary", precision = 12, scale = 2)
    private BigDecimal expectedSalary;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "INR";

    @Column(name = "notice_period_days")
    private Integer noticePeriodDays;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CandidateCompensation() {
    }

    public CandidateCompensation(Candidate candidate) {
        this.candidate = candidate;
        // Leave candidateId null so Spring Data JPA calls persist(); @MapsId assigns it from candidate.
    }

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    public void update(
            BigDecimal currentSalary,
            BigDecimal expectedSalary,
            String currency,
            Integer noticePeriodDays
    ) {
        this.currentSalary = currentSalary;
        this.expectedSalary = expectedSalary;
        this.currency = currency != null ? currency.trim().toUpperCase(java.util.Locale.ROOT) : "INR";
        this.noticePeriodDays = noticePeriodDays;
    }

    public Long getCandidateId() {
        return candidateId;
    }

    public BigDecimal getCurrentSalary() {
        return currentSalary;
    }

    public BigDecimal getExpectedSalary() {
        return expectedSalary;
    }

    public String getCurrency() {
        return currency;
    }

    public Integer getNoticePeriodDays() {
        return noticePeriodDays;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
