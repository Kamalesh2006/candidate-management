package com.example.candidates.repository.skill;

import com.example.candidates.domain.skill.Skill;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface SkillRepository extends JpaRepository<Skill, Long> {

    List<Skill> findByNormalizedNameIn(Collection<String> normalizedNames);

    /**
     * Concurrency-safe insert that ignores unique-key conflicts on {@code uk_skills_normalized_name}
     * without aborting the enclosing Hibernate transaction (supported on MySQL 8.x and H2 MODE=MySQL).
     * Returns 1 if inserted, 0 if another transaction already inserted the skill.
     */
    @Modifying
    @Query(
            value = "INSERT IGNORE INTO skills (name, normalized_name) VALUES (:name, :normalizedName)",
            nativeQuery = true
    )
    int insertIgnore(@Param("name") String name, @Param("normalizedName") String normalizedName);

    /**
     * Current read ({@code FOR SHARE} on MySQL 8, {@code FOR UPDATE} on H2) ordered deterministically
     * by {@code normalized_name}. Bypasses MySQL {@code REPEATABLE READ} stale snapshots so skills
     * committed by a racing transaction are always visible on the same DB connection.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT s FROM Skill s WHERE s.normalizedName IN :normalizedNames ORDER BY s.normalizedName ASC")
    List<Skill> findByNormalizedNameInForShare(@Param("normalizedNames") Collection<String> normalizedNames);

    List<Skill> findAllByOrderByNormalizedNameAsc();
}
