package com.example.candidates.repository.candidate;

import com.example.candidates.domain.candidate.CandidateCompensation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CandidateCompensationRepository extends JpaRepository<CandidateCompensation, Long> {
}
