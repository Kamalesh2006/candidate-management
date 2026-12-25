package com.example.candidates.repository;

import com.example.candidates.domain.CandidateCompensation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CandidateCompensationRepository extends JpaRepository<CandidateCompensation, Long> {
}
