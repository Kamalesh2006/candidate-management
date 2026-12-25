package com.example.candidates.domain.skill;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.Locale;
import java.util.Objects;

@Entity
@Table(name = "skills")
public class Skill {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 80)
    private String name;

    // Lowercase key guarantees consistent case-insensitive uniqueness across MySQL and H2.
    @Column(name = "normalized_name", nullable = false, length = 80, unique = true)
    private String normalizedName;

    protected Skill() {
        // Required by JPA
    }

    public Skill(String displayName) {
        String trimmed = displayName.trim();
        this.name = trimmed;
        this.normalizedName = normalize(trimmed);
    }

    public static String normalize(String rawName) {
        return rawName.trim().toLowerCase(Locale.ROOT);
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getNormalizedName() {
        return normalizedName;
    }

    // Equality is based on the natural unique key (normalizedName) so detached/new Skill
    // instances behave consistently inside HashSet collections.
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Skill other)) {
            return false;
        }
        return Objects.equals(normalizedName, other.normalizedName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(normalizedName);
    }
}
