package com.example.candidates.repository.candidate;

import com.example.candidates.domain.candidate.CandidatePhotoThumbnail;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CandidatePhotoThumbnailRepository extends JpaRepository<CandidatePhotoThumbnail, Long> {
}
