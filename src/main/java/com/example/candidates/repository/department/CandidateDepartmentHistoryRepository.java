package com.example.candidates.repository.department;

import com.example.candidates.domain.department.CandidateDepartmentHistory;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CandidateDepartmentHistoryRepository extends JpaRepository<CandidateDepartmentHistory, Long> {

    @EntityGraph(attributePaths = "department")
    List<CandidateDepartmentHistory> findByCandidateIdOrderByStartDateDescIdDesc(Long candidateId);

    Optional<CandidateDepartmentHistory> findFirstByCandidateIdAndEndDateIsNullOrderByStartDateDesc(Long candidateId);
}
