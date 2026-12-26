package com.example.candidates.controller.imports;

import com.example.candidates.dto.common.PageResponse;
import com.example.candidates.dto.imports.ImportJobErrorResponse;
import com.example.candidates.dto.imports.ImportJobResponse;
import com.example.candidates.service.imports.CandidateImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

@RestController
@RequestMapping("/api/v1/candidates/imports")
@Tag(name = "Bulk Candidate Imports", description = "Upload CSV files for asynchronous batched candidate creation")
public class CandidateImportController {

    private final CandidateImportService importService;

    public CandidateImportController(CandidateImportService importService) {
        this.importService = importService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Upload a CSV file for asynchronous batched candidate import (HR / ADMIN only)")
    public ResponseEntity<ImportJobResponse> uploadCsv(@RequestPart("file") MultipartFile file) {
        ImportJobResponse job = importService.submitCsvImport(file);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(job.id())
                .toUri();
        return ResponseEntity.accepted().location(location).body(job);
    }

    @GetMapping("/{jobId}")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Check bulk import job status and progress counts (HR / ADMIN only)")
    public ImportJobResponse getJob(@PathVariable Long jobId) {
        return importService.getJob(jobId);
    }

    @GetMapping("/{jobId}/errors")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "List paginated row-level validation/conflict errors for an import job (HR / ADMIN only)")
    public PageResponse<ImportJobErrorResponse> getJobErrors(
            @PathVariable Long jobId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return importService.getJobErrors(jobId, page, size);
    }
}
