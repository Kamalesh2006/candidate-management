package com.example.candidates.repository;

import com.example.candidates.domain.CandidateWhereabouts;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CandidateWhereaboutsRepository extends JpaRepository<CandidateWhereabouts, Long> {
}
