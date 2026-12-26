package com.example.candidates.service.imports;

import com.example.candidates.config.logging.LoggingAspect;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.domain.department.Department;
import com.example.candidates.domain.imports.ImportJob;
import com.example.candidates.domain.skill.Skill;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.example.candidates.repository.department.DepartmentRepository;
import com.example.candidates.repository.imports.ImportJobRepository;
import com.example.candidates.repository.skill.SkillRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Multi-pod safe background worker for bulk CSV candidate imports.
 *
 * <p>Uses {@code FOR UPDATE SKIP LOCKED} + lease expiry to claim one job at a time,
 * checkpoints progress per chunk ({@code last_processed_row}), performs true JDBC batch inserts
 * (avoiding Hibernate's {@code IDENTITY} single-row penalty), and enqueues PII-free
 * {@code outbox_events} so Kafka -> Elasticsearch indexing stays in sync automatically.
 */
@Service
public class CandidateImportWorkerJob {

    private static final Logger log = LoggerFactory.getLogger(CandidateImportWorkerJob.class);
    private static final ObjectMapper EVENT_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static final String INSERT_CANDIDATE_SQL = """
            INSERT INTO candidates (
                first_name, last_name, email, phone, current_title, current_company,
                years_experience, status, current_department_id, resume_url, notes,
                is_archived, created_at, updated_at, version
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE, ?, ?, 0)
            """;

    private static final String INSERT_CANDIDATE_SKILL_SQL =
            "INSERT INTO candidate_skills (candidate_id, skill_id) VALUES (?, ?)";

    private static final String INSERT_DEPT_HISTORY_SQL = """
            INSERT INTO candidate_department_history (
                candidate_id, department_id, role_title, start_date, end_date, notes, created_at
            ) VALUES (?, ?, ?, ?, NULL, 'Bulk CSV import', ?)
            """;

    private static final String INSERT_OUTBOX_SQL = """
            INSERT INTO outbox_events (
                event_id, aggregate_type, aggregate_id, event_type, payload,
                status, attempt_count, next_attempt_at, created_at
            ) VALUES (?, 'CANDIDATE', ?, 'CANDIDATE_CREATED', ?, 'PENDING', 0, ?, ?)
            """;

    private static final String INSERT_ERROR_SQL =
            "INSERT INTO import_job_errors (job_id, row_number, error_message, created_at) VALUES (?, ?, ?, ?)";

    private final ImportJobRepository importJobRepository;
    private final DepartmentRepository departmentRepository;
    private final SkillRepository skillRepository;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final Validator validator;
    private final int chunkSize;
    private final Duration leaseDuration;
    private final boolean workerEnabled;

    public CandidateImportWorkerJob(
            ImportJobRepository importJobRepository,
            DepartmentRepository departmentRepository,
            SkillRepository skillRepository,
            JdbcTemplate jdbcTemplate,
            TransactionTemplate transactionTemplate,
            Validator validator,
            @Value("${app.import.chunk-size:250}") int chunkSize,
            @Value("${app.import.lease-duration:60s}") Duration leaseDuration,
            @Value("${app.import.enabled:true}") boolean workerEnabled
    ) {
        this.importJobRepository = importJobRepository;
        this.departmentRepository = departmentRepository;
        this.skillRepository = skillRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
        this.validator = validator;
        this.chunkSize = chunkSize;
        this.leaseDuration = leaseDuration;
        this.workerEnabled = workerEnabled;
    }

    @Scheduled(fixedDelayString = "${app.import.poll-delay-ms:2000}")
    public void runScheduledPoll() {
        if (!workerEnabled) {
            return;
        }
        processNextAvailableJob();
    }

    public boolean processNextAvailableJob() {
        ClaimedJob claimed = claimNextJob();
        if (claimed == null) {
            return false;
        }

        long startNanos = System.nanoTime();
        try {
            String content = loadStagedCsv(claimed.jobId());
            if (content == null) {
                failJob(claimed.jobId(), "Staged CSV content is missing.");
                return true;
            }

            List<CsvCandidateParser.ParsedCsvRow> allRows = CsvCandidateParser.parseAllRows(content);
            Map<String, Long> departmentIdsByCode = loadDepartmentIdsByCode();

            int startRowExclusive = claimed.lastProcessedRow();
            List<CsvCandidateParser.ParsedCsvRow> remaining = allRows.stream()
                    .filter(r -> r.rowNumber() > startRowExclusive)
                    .toList();

            for (int offset = 0; offset < remaining.size(); offset += chunkSize) {
                int end = Math.min(offset + chunkSize, remaining.size());
                List<CsvCandidateParser.ParsedCsvRow> chunk = remaining.subList(offset, end);
                processChunk(claimed.jobId(), chunk, departmentIdsByCode);
            }

            completeJob(claimed.jobId());
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.info("IMPORT_COMPLETED jobId={} duration={}ms", claimed.jobId(), elapsedMs);
        } catch (Exception ex) {
            failJob(claimed.jobId(), "Import failed: " + ex.getClass().getSimpleName());
            log.error("IMPORT_FAILED jobId={} exception={}", claimed.jobId(), ex.getClass().getSimpleName(), ex);
        }
        return true;
    }

    private ClaimedJob claimNextJob() {
        Instant now = Instant.now();
        Instant leaseExpiry = now.plus(leaseDuration);
        return transactionTemplate.execute(status -> {
            Optional<ImportJob> next = importJobRepository.claimNextAvailableForUpdateSkipLocked(now);
            if (next.isEmpty()) {
                return null;
            }
            ImportJob job = next.get();
            job.claim(now, leaseExpiry);
            importJobRepository.save(job);
            return new ClaimedJob(job.getId(), job.getLastProcessedRow());
        });
    }

    private void processChunk(
            Long jobId,
            List<CsvCandidateParser.ParsedCsvRow> chunk,
            Map<String, Long> departmentIdsByCode
    ) {
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = Instant.now();
            List<RowError> errors = new ArrayList<>();
            List<CandidateCandidate> candidatesToInsert = new ArrayList<>();
            Set<String> seenEmailsInChunk = new HashSet<>();

            // 1. Parse + Bean-validate each row and deduplicate emails inside the chunk.
            List<ValidatedRow> validatedRows = new ArrayList<>();
            for (CsvCandidateParser.ParsedCsvRow rawRow : chunk) {
                if (rawRow.parseError() != null) {
                    errors.add(new RowError(rawRow.rowNumber(), rawRow.parseError()));
                    continue;
                }
                CandidateRequest req = rawRow.request();
                Set<ConstraintViolation<CandidateRequest>> violations = validator.validate(req);
                if (!violations.isEmpty()) {
                    String msg = violations.stream()
                            .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                            .sorted()
                            .limit(3)
                            .collect(Collectors.joining("; "));
                    errors.add(new RowError(rawRow.rowNumber(), msg));
                    continue;
                }

                String normalizedEmail = req.email().trim().toLowerCase(Locale.ROOT);
                if (!seenEmailsInChunk.add(normalizedEmail)) {
                    errors.add(new RowError(rawRow.rowNumber(), "Duplicate email within the same CSV batch."));
                    continue;
                }

                Long deptId = null;
                if (req.currentDepartmentCode() != null && !req.currentDepartmentCode().isBlank()) {
                    String deptCode = Department.normalizeCode(req.currentDepartmentCode());
                    deptId = departmentIdsByCode.get(deptCode);
                    if (deptId == null) {
                        errors.add(new RowError(rawRow.rowNumber(), "Unknown department code: " + deptCode));
                        continue;
                    }
                }
                validatedRows.add(new ValidatedRow(rawRow.rowNumber(), req, normalizedEmail, deptId));
            }

            // 2. Check existing emails in ONE query for the entire chunk.
            Set<String> existingEmails = findExistingEmails(
                    validatedRows.stream().map(ValidatedRow::normalizedEmail).toList()
            );

            Set<String> allRequestedSkills = new TreeSet<>();
            Map<String, String> displaySkillByNormalized = new TreeMap<>();
            for (ValidatedRow row : validatedRows) {
                if (existingEmails.contains(row.normalizedEmail())) {
                    errors.add(new RowError(row.rowNumber(), "Candidate with this email already exists."));
                    continue;
                }
                Set<String> normalizedSkills = new LinkedHashSet<>();
                if (row.request().skills() != null) {
                    for (String skill : row.request().skills()) {
                        if (skill != null && !skill.isBlank()) {
                            String trimmed = skill.trim();
                            String norm = Skill.normalize(trimmed);
                            normalizedSkills.add(norm);
                            allRequestedSkills.add(norm);
                            displaySkillByNormalized.putIfAbsent(norm, trimmed);
                        }
                    }
                }
                candidatesToInsert.add(new CandidateCandidate(row.request(), row.normalizedEmail(), row.departmentId(), normalizedSkills));
            }

            // 3. Batch-resolve all skills in the chunk (concurrency-safe INSERT IGNORE + FOR SHARE).
            Map<String, Long> skillIdsByNormalized = allRequestedSkills.isEmpty()
                    ? Map.of()
                    : resolveSkillIds(allRequestedSkills, displaySkillByNormalized);

            // 4. True JDBC batch inserts: candidates -> skills -> dept history -> outbox events.
            if (!candidatesToInsert.isEmpty()) {
                List<Long> candidateIds = batchInsertCandidates(candidatesToInsert, now);
                batchInsertSkills(candidateIds, candidatesToInsert, skillIdsByNormalized);
                batchInsertDepartmentHistory(candidateIds, candidatesToInsert, now);
                batchInsertOutboxEvents(candidateIds, now);
            }

            // 5. Batch-insert row-level errors (sanitized so no PII leaks).
            if (!errors.isEmpty()) {
                batchInsertErrors(jobId, errors, now);
            }

            // 6. Checkpoint progress and extend lease.
            int lastRow = chunk.get(chunk.size() - 1).rowNumber();
            ImportJob job = importJobRepository.findById(jobId).orElseThrow();
            job.recordChunkProgress(lastRow, candidatesToInsert.size(), errors.size(), now, now.plus(leaseDuration));
            importJobRepository.save(job);
        });
    }

    private Set<String> findExistingEmails(List<String> emails) {
        if (emails.isEmpty()) {
            return Set.of();
        }
        String placeholders = String.join(",", Collections.nCopies(emails.size(), "?"));
        String sql = "SELECT email FROM candidates WHERE email IN (" + placeholders + ")";
        List<String> found = jdbcTemplate.queryForList(sql, String.class, emails.toArray());
        return new HashSet<>(found);
    }

    private Map<String, Long> resolveSkillIds(
            Set<String> normalizedNames,
            Map<String, String> displayByNormalized
    ) {
        List<Skill> existing = skillRepository.findByNormalizedNameIn(normalizedNames);
        Map<String, Long> idsByNormalized = new HashMap<>();
        for (Skill skill : existing) {
            idsByNormalized.put(skill.getNormalizedName(), skill.getId());
        }

        List<String> missing = normalizedNames.stream()
                .filter(n -> !idsByNormalized.containsKey(n))
                .toList();
        if (!missing.isEmpty()) {
            for (String norm : missing) {
                skillRepository.insertIgnore(displayByNormalized.get(norm), norm);
            }
            List<Skill> loaded = skillRepository.findByNormalizedNameInForShare(missing);
            for (Skill skill : loaded) {
                idsByNormalized.put(skill.getNormalizedName(), skill.getId());
            }
        }
        return idsByNormalized;
    }

    private List<Long> batchInsertCandidates(List<CandidateCandidate> rows, Instant now) {
        Timestamp ts = Timestamp.from(now);
        return jdbcTemplate.execute((ConnectionCallback<List<Long>>) con -> {
            try (PreparedStatement ps = con.prepareStatement(INSERT_CANDIDATE_SQL, Statement.RETURN_GENERATED_KEYS)) {
                for (CandidateCandidate row : rows) {
                    CandidateRequest r = row.request();
                    ps.setString(1, r.firstName().trim());
                    ps.setString(2, r.lastName().trim());
                    ps.setString(3, row.normalizedEmail());
                    setNullableString(ps, 4, trimToNull(r.phone()));
                    setNullableString(ps, 5, trimToNull(r.currentTitle()));
                    setNullableString(ps, 6, trimToNull(r.currentCompany()));
                    ps.setBigDecimal(7, r.yearsExperience());
                    ps.setString(8, (r.status() != null ? r.status() : CandidateStatus.NEW).name());
                    if (row.departmentId() != null) {
                        ps.setLong(9, row.departmentId());
                    } else {
                        ps.setNull(9, Types.BIGINT);
                    }
                    setNullableString(ps, 10, trimToNull(r.resumeUrl()));
                    setNullableString(ps, 11, trimToNull(r.notes()));
                    ps.setTimestamp(12, ts);
                    ps.setTimestamp(13, ts);
                    ps.addBatch();
                }
                ps.executeBatch();

                List<Long> generatedIds = new ArrayList<>(rows.size());
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    while (keys.next()) {
                        generatedIds.add(keys.getLong(1));
                    }
                }
                if (generatedIds.size() != rows.size()) {
                    throw new IllegalStateException(
                            "Expected " + rows.size() + " generated candidate IDs, got " + generatedIds.size()
                    );
                }
                return generatedIds;
            }
        });
    }

    private void batchInsertSkills(
            List<Long> candidateIds,
            List<CandidateCandidate> rows,
            Map<String, Long> skillIdsByNormalized
    ) {
        List<long[]> pairs = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Long candidateId = candidateIds.get(i);
            for (String skillNorm : rows.get(i).normalizedSkills()) {
                Long skillId = skillIdsByNormalized.get(skillNorm);
                if (skillId != null) {
                    pairs.add(new long[]{candidateId, skillId});
                }
            }
        }
        if (pairs.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_CANDIDATE_SKILL_SQL, pairs, 250, (ps, pair) -> {
            ps.setLong(1, pair[0]);
            ps.setLong(2, pair[1]);
        });
    }

    private void batchInsertDepartmentHistory(List<Long> candidateIds, List<CandidateCandidate> rows, Instant now) {
        List<DeptAssignment> assignments = new ArrayList<>();
        Date today = Date.valueOf(LocalDate.now());
        Timestamp ts = Timestamp.from(now);
        for (int i = 0; i < rows.size(); i++) {
            CandidateCandidate row = rows.get(i);
            if (row.departmentId() != null) {
                assignments.add(new DeptAssignment(candidateIds.get(i), row.departmentId(), trimToNull(row.request().currentTitle())));
            }
        }
        if (assignments.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_DEPT_HISTORY_SQL, assignments, 250, (ps, a) -> {
            ps.setLong(1, a.candidateId());
            ps.setLong(2, a.departmentId());
            setNullableString(ps, 3, a.roleTitle());
            ps.setDate(4, today);
            ps.setTimestamp(5, ts);
        });
    }

    private void batchInsertOutboxEvents(List<Long> candidateIds, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.batchUpdate(INSERT_OUTBOX_SQL, candidateIds, 250, (ps, candidateId) -> {
            String eventId = UUID.randomUUID().toString();
            CandidateLifecycleEvent event = new CandidateLifecycleEvent(
                    eventId, CandidateEventType.CANDIDATE_CREATED, candidateId, now, "bulk-import"
            );
            String payload;
            try {
                payload = EVENT_MAPPER.writeValueAsString(event);
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Failed to serialize bulk import outbox event.", ex);
            }
            ps.setString(1, eventId);
            ps.setLong(2, candidateId);
            ps.setString(3, payload);
            ps.setTimestamp(4, ts);
            ps.setTimestamp(5, ts);
        });
    }

    private void batchInsertErrors(Long jobId, List<RowError> errors, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.batchUpdate(INSERT_ERROR_SQL, errors, 250, (ps, err) -> {
            ps.setLong(1, jobId);
            ps.setInt(2, err.rowNumber());
            String safe = LoggingAspect.redactSensitive(err.message());
            ps.setString(3, safe.length() > 500 ? safe.substring(0, 500) : safe);
            ps.setTimestamp(4, ts);
        });
    }

    private String loadStagedCsv(Long jobId) {
        List<String> results = jdbcTemplate.query(
                "SELECT content FROM import_job_files WHERE job_id = ?",
                (rs, rowNum) -> rs.getString(1),
                jobId
        );
        return results.isEmpty() ? null : results.get(0);
    }

    private void completeJob(Long jobId) {
        Instant now = Instant.now();
        transactionTemplate.executeWithoutResult(status -> {
            importJobRepository.findById(jobId).ifPresent(job -> {
                job.complete(now);
                importJobRepository.save(job);
            });
            // Free staged CSV storage immediately once all chunks are processed.
            jdbcTemplate.update("DELETE FROM import_job_files WHERE job_id = ?", jobId);
        });
    }

    private void failJob(Long jobId, String errorMessage) {
        Instant now = Instant.now();
        transactionTemplate.executeWithoutResult(status -> {
            importJobRepository.findById(jobId).ifPresent(job -> {
                job.fail(errorMessage, now);
                importJobRepository.save(job);
            });
            jdbcTemplate.update("DELETE FROM import_job_files WHERE job_id = ?", jobId);
        });
    }

    private Map<String, Long> loadDepartmentIdsByCode() {
        Map<String, Long> map = new LinkedHashMap<>();
        for (Department d : departmentRepository.findAll()) {
            map.put(d.getCode(), d.getId());
        }
        return map;
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws java.sql.SQLException {
        if (value != null) {
            ps.setString(index, value);
        } else {
            ps.setNull(index, Types.VARCHAR);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ClaimedJob(Long jobId, int lastProcessedRow) {
    }

    private record ValidatedRow(int rowNumber, CandidateRequest request, String normalizedEmail, Long departmentId) {
    }

    private record CandidateCandidate(
            CandidateRequest request,
            String normalizedEmail,
            Long departmentId,
            Set<String> normalizedSkills
    ) {
    }

    private record DeptAssignment(Long candidateId, Long departmentId, String roleTitle) {
    }

    private record RowError(int rowNumber, String message) {
    }
}
