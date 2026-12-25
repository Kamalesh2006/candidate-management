package com.example.candidates.repository;

import com.example.candidates.domain.Skill;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface SkillRepository extends JpaRepository<Skill, Long> {

    List<Skill> findByNormalizedNameIn(Collection<String> normalizedNames);

    List<Skill> findAllByOrderByNormalizedNameAsc();
}
