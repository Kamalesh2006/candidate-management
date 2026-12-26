package com.example.candidates.domain.candidate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import com.example.candidates.domain.department.Department;
import com.example.candidates.domain.skill.Skill;

/**
 * Lean core candidate entity. Sensitive whereabouts and compensation are intentionally
 * segregated into candidate_whereabouts and candidate_compensation so general list queries
 * never select residential addresses or salary data.
 */
@Entity
@Table(name = "candidates")
public class Candidate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    @Column(name = "email", nullable = false, length = 255, unique = true)
    private String email;

    @Column(name = "phone", length = 30)
    private String phone;

    @Column(name = "current_title", length = 150)
    private String currentTitle;

    @Column(name = "current_company", length = 150)
    private String currentCompany;

    @Column(name = "years_experience", nullable = false, precision = 4, scale = 1)
    private BigDecimal yearsExperience;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private CandidateStatus status = CandidateStatus.NEW;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "current_department_id")
    private Department currentDepartment;

    @Column(name = "resume_url", length = 500)
    private String resumeUrl;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "is_archived", nullable = false)
    private boolean archived = false;

    @Column(name = "has_photo", nullable = false)
    private boolean hasPhoto = false;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // Optimistic locking prevents lost updates when multiple users edit the same candidate concurrently.
    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    // @BatchSize avoids N+1 queries when mapping paginated candidate lists without
    // triggering Hibernate's in-memory pagination warning (HHH90003004).
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "candidate_skills",
            joinColumns = @JoinColumn(name = "candidate_id"),
            inverseJoinColumns = @JoinColumn(name = "skill_id")
    )
    @BatchSize(size = 50)
    private Set<Skill> skills = new LinkedHashSet<>();

    protected Candidate() {
    }

    public Candidate(
            String firstName,
            String lastName,
            String email,
            String phone,
            String currentTitle,
            String currentCompany,
            BigDecimal yearsExperience,
            CandidateStatus status,
            Department currentDepartment,
            String resumeUrl,
            String notes
    ) {
        this.firstName = firstName;
        this.lastName = lastName;
        this.email = email;
        this.phone = phone;
        this.currentTitle = currentTitle;
        this.currentCompany = currentCompany;
        this.yearsExperience = yearsExperience != null ? yearsExperience : BigDecimal.ZERO;
        this.status = status != null ? status : CandidateStatus.NEW;
        this.currentDepartment = currentDepartment;
        this.resumeUrl = resumeUrl;
        this.notes = notes;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public void updateProfile(
            String firstName,
            String lastName,
            String email,
            String phone,
            String currentTitle,
            String currentCompany,
            BigDecimal yearsExperience,
            CandidateStatus status,
            String resumeUrl,
            String notes
    ) {
        this.firstName = firstName;
        this.lastName = lastName;
        this.email = email;
        this.phone = phone;
        this.currentTitle = currentTitle;
        this.currentCompany = currentCompany;
        this.yearsExperience = yearsExperience != null ? yearsExperience : BigDecimal.ZERO;
        this.status = status;
        this.resumeUrl = resumeUrl;
        this.notes = notes;
    }

    public void assignDepartment(Department department) {
        this.currentDepartment = department;
    }

    public void replaceSkills(Set<Skill> newSkills) {
        this.skills.clear();
        this.skills.addAll(newSkills);
    }

    public void changeStatus(CandidateStatus newStatus) {
        this.status = newStatus;
    }

    public void archive() {
        if (!this.archived) {
            this.archived = true;
            this.archivedAt = Instant.now();
        }
    }

    public void restore() {
        this.archived = false;
        this.archivedAt = null;
    }

    public Long getId() {
        return id;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getEmail() {
        return email;
    }

    public String getPhone() {
        return phone;
    }

    public String getCurrentTitle() {
        return currentTitle;
    }

    public String getCurrentCompany() {
        return currentCompany;
    }

    public BigDecimal getYearsExperience() {
        return yearsExperience;
    }

    public CandidateStatus getStatus() {
        return status;
    }

    public Department getCurrentDepartment() {
        return currentDepartment;
    }

    public String getResumeUrl() {
        return resumeUrl;
    }

    public String getNotes() {
        return notes;
    }

    public boolean isArchived() {
        return archived;
    }

    public boolean hasPhoto() {
        return hasPhoto;
    }

    public void setHasPhoto(boolean hasPhoto) {
        this.hasPhoto = hasPhoto;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    public Set<Skill> getSkills() {
        return Collections.unmodifiableSet(skills);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Candidate other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
