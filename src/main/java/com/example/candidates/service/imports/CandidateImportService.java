package com.example.candidates.service.imports;

import com.example.candidates.config.security.RequestSecurityFilter;
import com.example.candidates.domain.imports.ImportJob;
import com.example.candidates.domain.imports.ImportJobStatus;
import com.example.candidates.dto.common.PageResponse;
import com.example.candidates.dto.imports.ImportJobErrorResponse;
import com.example.candidates.dto.imports.ImportJobResponse;
import com.example.candidates.exception.domain.DuplicateResourceException;
import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.ResourceNotFoundException;
import com.example.candidates.repository.imports.ImportJobErrorRepository;
import com.example.candidates.repository.imports.ImportJobRepository;
import com.example.candidates.security.rbac.SecurityUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Accepts CSV uploads, validates structure/limits, stages the CSV inside MySQL
 * ({@code import_job_files}) for multi-pod portability, and returns immediately
 * so {@link CandidateImportWorkerJob} processes rows asynchronously in batches.
 */
@Service
public class CandidateImportService {

    private static final int MAX_ERROR_PAGE_SIZE = 100;
    private static final Duration DEDUP_WINDOW = Duration.ofHours(24);
    private static final List<ImportJobStatus> DEDUP_STATUSES = List.of(
            ImportJobStatus.PENDING,
            ImportJobStatus.PROCESSING,
            ImportJobStatus.COMPLETED,
            ImportJobStatus.COMPLETED_WITH_ERRORS
    );

    private final ImportJobRepository importJobRepository;
    private final ImportJobErrorRepository importJobErrorRepository;
    private final JdbcTemplate jdbcTemplate;
    private final long maxFileBytes;
    private final int maxRows;

    public CandidateImportService(
            ImportJobRepository importJobRepository,
            ImportJobErrorRepository importJobErrorRepository,
            JdbcTemplate jdbcTemplate,
            @Value("${app.import.max-file-bytes:10485760}") long maxFileBytes,
            @Value("${app.import.max-rows:50000}") int maxRows
    ) {
        this.importJobRepository = importJobRepository;
        this.importJobErrorRepository = importJobErrorRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.maxFileBytes = maxFileBytes;
        this.maxRows = maxRows;
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public ImportJobResponse submitCsvImport(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("CSV file is required and must not be empty.");
        }
        if (file.getSize() > maxFileBytes) {
            throw new InvalidRequestException(
                    "CSV file exceeds maximum allowed size of " + RequestSecurityFilter.formatSize(maxFileBytes) + "."
            );
        }

        String safeFileName = sanitizeFileName(file.getOriginalFilename());
        String lowerName = safeFileName.toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".csv")) {
            throw new InvalidRequestException("Only .csv files are supported for bulk candidate import.");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new InvalidRequestException("Could not read uploaded CSV file.");
        }

        String content = new String(bytes, StandardCharsets.UTF_8);
        CsvCandidateParser.HeaderAndCount parsed = CsvCandidateParser.validateAndCountRows(content, maxRows);

        String actor = SecurityUtils.currentActor();
        String fileHash = sha256Hex(bytes);
        Instant now = Instant.now();

        // Reject duplicate uploads of the exact same CSV within 24 hours instead of silently reporting success.
        Optional<ImportJob> existing = importJobRepository
                .findFirstByCreatedByAndFileHashAndStatusInAndCreatedAtAfterOrderByIdDesc(
                        actor, fileHash, DEDUP_STATUSES, now.minus(DEDUP_WINDOW)
                );
        if (existing.isPresent()) {
            ImportJob prev = existing.get();
            throw new DuplicateResourceException(
                    "This exact CSV file was already uploaded in import job #" + prev.getId()
                            + " (status: " + prev.getStatus() + ")."
            );
        }

        ImportJob job = importJobRepository.save(new ImportJob(
                actor, safeFileName, fileHash, parsed.dataRowCount(), now
        ));

        jdbcTemplate.update(
                "INSERT INTO import_job_files (job_id, content, created_at) VALUES (?, ?, ?)",
                job.getId(), content, Timestamp.from(now)
        );
        return ImportJobResponse.from(job);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public ImportJobResponse getJob(Long jobId) {
        ImportJob job = importJobRepository.findById(jobId)
                .orElseThrow(() -> new ResourceNotFoundException("Import job not found with id: " + jobId));
        return ImportJobResponse.from(job);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public PageResponse<ImportJobErrorResponse> getJobErrors(Long jobId, int page, int size) {
        if (!importJobRepository.existsById(jobId)) {
            throw new ResourceNotFoundException("Import job not found with id: " + jobId);
        }
        if (page < 0) {
            throw new InvalidRequestException("Page index must be 0 or greater.");
        }
        if (size < 1 || size > MAX_ERROR_PAGE_SIZE) {
            throw new InvalidRequestException("Page size must be between 1 and " + MAX_ERROR_PAGE_SIZE + ".");
        }
        Page<ImportJobErrorResponse> result = importJobErrorRepository
                .findByJobIdOrderByRowNumberAsc(jobId, PageRequest.of(page, size))
                .map(ImportJobErrorResponse::from);
        return PageResponse.from(result, r -> r, null);
    }

    private String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "candidates.csv";
        }
        String base = rawName.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        String cleaned = base.replaceAll("[\\r\\n\\x00]", "").trim();
        if (cleaned.isEmpty()) {
            return "candidates.csv";
        }
        return cleaned.length() > 255 ? cleaned.substring(0, 255) : cleaned;
    }

    private String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable.", ex);
        }
    }
}
