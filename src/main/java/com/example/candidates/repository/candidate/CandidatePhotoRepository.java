package com.example.candidates.repository.candidate;

import com.example.candidates.domain.candidate.CandidatePhoto;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CandidatePhotoRepository extends JpaRepository<CandidatePhoto, Long> {
}
