package com.example.candidates.repository.imports;

import com.example.candidates.domain.imports.ImportJobError;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportJobErrorRepository extends JpaRepository<ImportJobError, Long> {

    Page<ImportJobError> findByJobIdOrderByRowNumberAsc(Long jobId, Pageable pageable);
}
