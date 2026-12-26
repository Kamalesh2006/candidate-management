package com.example.candidates.service.candidate;

import com.example.candidates.config.cache.RedisCacheConfig;
import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.department.CandidateDepartmentHistory;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.domain.department.Department;
import com.example.candidates.domain.skill.Skill;
import com.example.candidates.dto.candidate.CandidateBulkActionResponse;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.dto.candidate.CandidateResponse;
import com.example.candidates.dto.filter.CandidateSearchCriteria;
import com.example.candidates.dto.filter.CandidateSearchRequest;
import com.example.candidates.dto.common.CursorPageResponse;
import com.example.candidates.dto.filter.FilterCondition;
import com.example.candidates.dto.filter.FilterOperator;
import com.example.candidates.dto.common.PageResponse;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.filter.SortClause;
import com.example.candidates.exception.domain.DuplicateResourceException;
import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.ResourceNotFoundException;
import com.example.candidates.repository.department.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.filter.CandidateFilterField;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.filter.CandidateSpecifications;
import com.example.candidates.repository.department.DepartmentRepository;
import com.example.candidates.repository.skill.SkillRepository;
import com.example.candidates.security.rbac.SecurityUtils;
import com.example.candidates.service.messaging.OutboxService;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

@Service
public class CandidateService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
    public static final int MAX_EXPORT_ROWS = 10_000;
    private static final int EXPORT_BATCH_SIZE = 250;
    public static final int MAX_OFFSET = 10_000;
    public static final int MAX_QUERY_LENGTH = 100;
    public static final int MAX_SKILL_FILTERS = 10;
    public static final int MAX_DYNAMIC_FILTERS = 15;
    public static final int MAX_SORT_CLAUSES = 3;
    public static final String SKILLS_CACHE = "skills";

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "id",
            "firstName",
            "lastName",
            "email",
            "yearsExperience",
            "status",
            "createdAt",
            "updatedAt"
    );

    private static final ObjectMapper CURSOR_MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private final CandidateRepository candidateRepository;
    private final SkillRepository skillRepository;
    private final DepartmentRepository departmentRepository;
    private final CandidateDepartmentHistoryRepository departmentHistoryRepository;
    private final CacheManager cacheManager;
    private final OutboxService outboxService;

    public CandidateService(
            CandidateRepository candidateRepository,
            SkillRepository skillRepository,
            DepartmentRepository departmentRepository,
            CandidateDepartmentHistoryRepository departmentHistoryRepository,
            CacheManager cacheManager,
            OutboxService outboxService
    ) {
        this.candidateRepository = candidateRepository;
        this.skillRepository = skillRepository;
        this.departmentRepository = departmentRepository;
        this.departmentHistoryRepository = departmentHistoryRepository;
        this.cacheManager = cacheManager;
        this.outboxService = outboxService;
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    public CandidateResponse create(CandidateRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        ensureEmailAvailableForCreate(normalizedEmail);

        Department department = resolveDepartment(request.currentDepartmentCode());
        Candidate candidate = new Candidate(
                request.firstName().trim(),
                request.lastName().trim(),
                normalizedEmail,
                trimToNull(request.phone()),
                trimToNull(request.currentTitle()),
                trimToNull(request.currentCompany()),
                request.yearsExperience() != null ? request.yearsExperience() : BigDecimal.ZERO,
                request.status() != null ? request.status() : CandidateStatus.NEW,
                department,
                trimToNull(request.resumeUrl()),
                trimToNull(request.notes())
        );

        candidate.replaceSkills(resolveSkills(request.skills()));
        Candidate saved = candidateRepository.save(candidate);

        if (department != null) {
            departmentHistoryRepository.save(new CandidateDepartmentHistory(
                    saved, department, saved.getCurrentTitle(), LocalDate.now(), "Initial assignment"
            ));
        }
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_CREATED, saved.getId());
        return CandidateResponse.from(saved);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#id", condition = "!#includeArchived")
    public CandidateResponse getById(Long id, boolean includeArchived) {
        Candidate candidate = candidateRepository.findWithSkillsById(id)
                .filter(c -> includeArchived || !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found with id: " + id));
        return CandidateResponse.from(candidate);
    }

    @Transactional(readOnly = true)
    public PageResponse<CandidateResponse> search(
            CandidateSearchCriteria criteria,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        return search(criteria, page, size, sortBy, sortDir, null);
    }

    /**
     * Unified list query supporting search, filters, filterBy, sorting, offset pagination,
     * and O(log N) cursor (keyset) pagination. When cursor is supplied, COUNT(*) is skipped.
     */
    @Transactional(readOnly = true)
    public PageResponse<CandidateResponse> search(
            CandidateSearchCriteria criteria,
            int page,
            int size,
            String sortBy,
            String sortDir,
            String cursor
    ) {
        validateSearchGuardrails(criteria);
        enforceFilterAccessControl(criteria);
        validateRanges(criteria.minExperience(), criteria.maxExperience(), "experience");
        validateRanges(criteria.minSalary(), criteria.maxSalary(), "salary");

        String field = (sortBy == null || sortBy.isBlank()) ? "updatedAt" : resolveSortableField(sortBy);
        if (!ALLOWED_SORT_FIELDS.contains(field)) {
            throw new InvalidRequestException(
                    "Invalid sort field '" + sortBy + "'. Allowed fields: " + ALLOWED_SORT_FIELDS
            );
        }
        Sort.Direction direction = parseSortDirection(sortDir);
        Sort sort = singleFieldSort(field, direction);

        if (cursor != null && !cursor.isBlank()) {
            return executeCursorQuery(criteria, size, field, direction, sort, cursor);
        }

        Pageable pageable = buildPageableWithSort(page, size, sort);
        Page<Candidate> result = candidateRepository.findAll(CandidateSpecifications.matching(criteria), pageable);
        String nextCursor = null;
        if (result.hasNext() && !result.getContent().isEmpty()) {
            Candidate last = result.getContent().get(result.getContent().size() - 1);
            nextCursor = encodeCursor(field, direction, last);
        }
        return PageResponse.from(result, CandidateResponse::from, nextCursor);
    }

    @Transactional(readOnly = true)
    public PageResponse<CandidateResponse> searchStructured(CandidateSearchRequest request) {
        List<FilterCondition> filters = request.filterBy() != null ? request.filterBy() : List.of();
        CandidateSearchCriteria criteria = new CandidateSearchCriteria(
                request.search(),
                Set.of(),
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                Boolean.TRUE.equals(request.includeArchived()),
                filters
        );
        validateSearchGuardrails(criteria);
        enforceFilterAccessControl(criteria);

        int page = request.page() != null ? request.page() : 0;
        int size = request.size() != null ? request.size() : DEFAULT_PAGE_SIZE;
        List<SortClause> sortClauses = request.sort() != null ? request.sort() : List.of();

        if (request.cursor() != null && !request.cursor().isBlank()) {
            if (sortClauses.size() > 1) {
                throw new InvalidRequestException(
                        "Cursor pagination supports a single primary sort field (with automatic id tie-breaker)."
                );
            }
            String field = sortClauses.isEmpty() ? "updatedAt" : resolveSortableField(sortClauses.get(0).field());
            if (!ALLOWED_SORT_FIELDS.contains(field)) {
                throw new InvalidRequestException(
                        "Invalid sort field '" + field + "'. Allowed fields: " + ALLOWED_SORT_FIELDS
                );
            }
            Sort.Direction direction = sortClauses.isEmpty()
                    ? Sort.Direction.DESC
                    : parseSortDirection(sortClauses.get(0).direction());
            return executeCursorQuery(criteria, size, field, direction, singleFieldSort(field, direction), request.cursor());
        }

        Sort sort = buildMultiSort(sortClauses);
        Pageable pageable = buildPageableWithSort(page, size, sort);
        Page<Candidate> result = candidateRepository.findAll(CandidateSpecifications.matching(criteria), pageable);

        String nextCursor = null;
        if (result.hasNext() && !result.getContent().isEmpty() && sortClauses.size() <= 1) {
            String field = sortClauses.isEmpty() ? "updatedAt" : resolveSortableField(sortClauses.get(0).field());
            Sort.Direction direction = sortClauses.isEmpty()
                    ? Sort.Direction.DESC
                    : parseSortDirection(sortClauses.get(0).direction());
            Candidate last = result.getContent().get(result.getContent().size() - 1);
            nextCursor = encodeCursor(field, direction, last);
        }
        return PageResponse.from(result, CandidateResponse::from, nextCursor);
    }

    /**
     * Kept for backwards compatibility; delegates directly to the unified search() cursor path.
     */
    @Transactional(readOnly = true)
    public CursorPageResponse<CandidateResponse> listByCursor(String cursor, int size) {
        CandidateSearchCriteria activeOnly = new CandidateSearchCriteria(
                null, Set.of(), null, null, null, null, null, List.of(), null, false
        );
        PageResponse<CandidateResponse> response;
        if (cursor == null || cursor.isBlank()) {
            response = executeCursorQuery(
                    activeOnly, size, "updatedAt", Sort.Direction.DESC,
                    singleFieldSort("updatedAt", Sort.Direction.DESC), null
            );
        } else {
            response = executeCursorQuery(
                    activeOnly, size, "updatedAt", Sort.Direction.DESC,
                    singleFieldSort("updatedAt", Sort.Direction.DESC), cursor
            );
        }
        return new CursorPageResponse<>(response.items(), response.size(), response.nextCursor(), response.hasMore());
    }

    private PageResponse<CandidateResponse> executeCursorQuery(
            CandidateSearchCriteria criteria,
            int size,
            String sortField,
            Sort.Direction direction,
            Sort sort,
            String rawCursor
    ) {
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }

        Specification<Candidate> spec = CandidateSpecifications.matching(criteria);
        boolean isFirstPage = rawCursor == null || rawCursor.isBlank();
        if (!isFirstPage) {
            CursorToken token = decodeCursor(rawCursor);
            if (!token.field().equals(sortField) || !token.direction().equalsIgnoreCase(direction.name())) {
                throw new InvalidRequestException(
                        "Cursor does not match requested sortBy='" + sortField + "' and sortDir='"
                                + direction.name().toLowerCase(Locale.ROOT) + "'."
                );
            }
            spec = spec.and(CandidateSpecifications.afterCursor(sortField, direction, token.value(), token.id()));
        }

        // Spring Data Fluent API fetches size + 1 rows directly with zero COUNT(*) query.
        List<Candidate> fetched = candidateRepository.findBy(
                spec,
                q -> q.sortBy(sort).limit(size + 1).all()
        );

        boolean hasMore = fetched.size() > size;
        List<Candidate> slice = hasMore ? fetched.subList(0, size) : fetched;
        List<CandidateResponse> items = slice.stream().map(CandidateResponse::from).toList();

        String nextCursor = null;
        if (hasMore && !slice.isEmpty()) {
            Candidate last = slice.get(slice.size() - 1);
            nextCursor = encodeCursor(sortField, direction, last);
        }
        return PageResponse.fromCursor(items, items.size(), nextCursor, hasMore, isFirstPage);
    }

    public List<FilterCondition> parseFilterByParams(String[] rawFilters) {
        if (rawFilters == null || rawFilters.length == 0) {
            return List.of();
        }
        List<FilterCondition> parsed = new ArrayList<>();
        for (String raw : rawFilters) {
            if (raw == null || raw.isBlank()) {
                throw new InvalidRequestException(
                        "filterBy must not be blank. Expected JSON array "
                                + "[{\"columnName\":\"department\",\"operation\":\"IN\",\"value\":[\"ENG\"]}] "
                                + "or 'columnName:operation:value'."
                );
            }
            String trimmed = raw.trim();
            if (trimmed.startsWith("[")) {
                parseJsonFilterArray(trimmed, parsed);
            } else if (trimmed.startsWith("{")) {
                parseJsonFilterObject(trimmed, parsed);
            } else {
                parseCompactFilter(trimmed, parsed);
            }
            if (parsed.size() > MAX_DYNAMIC_FILTERS) {
                throw new InvalidRequestException("At most " + MAX_DYNAMIC_FILTERS + " filterBy conditions are allowed.");
            }
        }
        return parsed;
    }

    private void parseJsonFilterArray(String json, List<FilterCondition> out) {
        try {
            FilterCondition[] conditions = CURSOR_MAPPER.readValue(json, FilterCondition[].class);
            for (FilterCondition condition : conditions) {
                validateParsedCondition(condition);
                out.add(condition);
            }
        } catch (java.io.IOException ex) {
            throw new InvalidRequestException(
                    "Invalid JSON array in filterBy. Example: "
                            + "[{\"columnName\":\"department\",\"operation\":\"IN\",\"value\":[\"ENG\",\"PLATFORM\"]}]"
            );
        }
    }

    private void parseJsonFilterObject(String json, List<FilterCondition> out) {
        try {
            FilterCondition condition = CURSOR_MAPPER.readValue(json, FilterCondition.class);
            validateParsedCondition(condition);
            out.add(condition);
        } catch (java.io.IOException ex) {
            throw new InvalidRequestException(
                    "Invalid JSON object in filterBy. Example: "
                            + "{\"columnName\":\"status\",\"operation\":\"=\",\"value\":\"INTERVIEW\"}"
            );
        }
    }

    private void parseCompactFilter(String expr, List<FilterCondition> out) {
        String[] parts = expr.split(":", 3);
        if (parts.length < 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw new InvalidRequestException(
                    "Invalid filterBy expression. Expected JSON array "
                            + "[{\"columnName\":\"department\",\"operation\":\"IN\",\"value\":[\"ENG\"]}] "
                            + "or 'columnName:operation:value'."
            );
        }
        FilterOperator operator = FilterOperator.parse(parts[1]);
        out.add(new FilterCondition(parts[0].trim(), operator, parts[2].trim()));
    }

    private void validateParsedCondition(FilterCondition condition) {
        if (condition == null
                || condition.columnName() == null || condition.columnName().isBlank()
                || condition.operation() == null
                || condition.value() == null) {
            throw new InvalidRequestException(
                    "Each filterBy entry requires non-blank 'columnName' (or 'filterBy'), 'operation', and 'value'."
            );
        }
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#id"),
            @CacheEvict(cacheNames = RedisCacheConfig.DEPARTMENT_HISTORY_CACHE, key = "#id")
    })
    public CandidateResponse update(Long id, CandidateRequest request) {
        Candidate candidate = candidateRepository.findWithSkillsById(id)
                .filter(c -> !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Active candidate not found with id: " + id));
        verifyExpectedVersion(candidate, request.expectedVersion());

        String normalizedEmail = normalizeEmail(request.email());
        if (candidateRepository.existsByEmailAndIdNot(normalizedEmail, id)) {
            throw new DuplicateResourceException("Another candidate already uses email: " + normalizedEmail);
        }

        CandidateStatus nextStatus = request.status() != null ? request.status() : candidate.getStatus();
        candidate.updateProfile(
                request.firstName().trim(),
                request.lastName().trim(),
                normalizedEmail,
                trimToNull(request.phone()),
                trimToNull(request.currentTitle()),
                trimToNull(request.currentCompany()),
                request.yearsExperience() != null ? request.yearsExperience() : BigDecimal.ZERO,
                nextStatus,
                trimToNull(request.resumeUrl()),
                trimToNull(request.notes())
        );

        if (request.currentDepartmentCode() != null && !request.currentDepartmentCode().isBlank()) {
            Department target = resolveDepartment(request.currentDepartmentCode());
            if (!Objects.equals(candidate.getCurrentDepartment(), target)) {
                LocalDate today = LocalDate.now();
                departmentHistoryRepository.findFirstByCandidateIdAndEndDateIsNullOrderByStartDateDesc(id)
                        .ifPresent(active -> {
                            active.closeOn(today.minusDays(1));
                            departmentHistoryRepository.save(active);
                        });
                candidate.assignDepartment(target);
                departmentHistoryRepository.save(new CandidateDepartmentHistory(
                        candidate, target, candidate.getCurrentTitle(), today, "Updated via profile"
                ));
            }
        }

        candidate.replaceSkills(resolveSkills(request.skills()));
        Candidate saved = candidateRepository.saveAndFlush(candidate);
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_UPDATED, saved.getId());
        return CandidateResponse.from(saved);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#id")
    public CandidateResponse updateStatus(Long id, CandidateStatus status, Long expectedVersion) {
        Candidate candidate = candidateRepository.findWithSkillsById(id)
                .filter(c -> !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Active candidate not found with id: " + id));
        verifyExpectedVersion(candidate, expectedVersion);

        candidate.changeStatus(status);
        Candidate saved = candidateRepository.saveAndFlush(candidate);
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_STATUS_CHANGED, saved.getId());
        return CandidateResponse.from(saved);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#id")
    public void archive(Long id) {
        Candidate candidate = candidateRepository.findById(id)
                .filter(c -> !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Active candidate not found with id: " + id));
        candidate.archive();
        candidateRepository.save(candidate);
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_ARCHIVED, candidate.getId());
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#id")
    public CandidateResponse restore(Long id) {
        Candidate candidate = candidateRepository.findWithSkillsById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found with id: " + id));
        if (!candidate.isArchived()) {
            throw new InvalidRequestException("Candidate with id " + id + " is not archived.");
        }
        candidate.restore();
        Candidate saved = candidateRepository.saveAndFlush(candidate);
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_RESTORED, saved.getId());
        return CandidateResponse.from(saved);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public CandidateBulkActionResponse bulkArchive(List<Long> ids) {
        return applyBulkArchiveState(ids, true);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public CandidateBulkActionResponse bulkRestore(List<Long> ids) {
        return applyBulkArchiveState(ids, false);
    }

    // One SELECT ... IN for all ids instead of N per-id requests; missing or already-in-state ids are skipped.
    private CandidateBulkActionResponse applyBulkArchiveState(List<Long> ids, boolean archive) {
        Set<Long> requested = new LinkedHashSet<>(ids);
        Map<Long, Candidate> found = new LinkedHashMap<>();
        candidateRepository.findAllById(requested).forEach(c -> found.put(c.getId(), c));

        List<Long> succeeded = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();
        Cache candidatesCache = cacheManager.getCache(RedisCacheConfig.CANDIDATES_CACHE);
        for (Long id : requested) {
            Candidate candidate = found.get(id);
            if (candidate == null || candidate.isArchived() == archive) {
                skipped.add(id);
                continue;
            }
            if (archive) {
                candidate.archive();
            } else {
                candidate.restore();
            }
            outboxService.enqueueCandidateEvent(
                    archive ? CandidateEventType.CANDIDATE_ARCHIVED : CandidateEventType.CANDIDATE_RESTORED, id);
            if (candidatesCache != null) {
                candidatesCache.evict(id);
            }
            succeeded.add(id);
        }
        candidateRepository.flush();
        return new CandidateBulkActionResponse(succeeded, skipped);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public byte[] exportCsv(CandidateSearchCriteria criteria, String sortBy, String sortDir) {
        validateSearchGuardrails(criteria);
        enforceFilterAccessControl(criteria);
        String field = (sortBy == null || sortBy.isBlank()) ? "updatedAt" : resolveSortableField(sortBy);
        if (!ALLOWED_SORT_FIELDS.contains(field)) {
            throw new InvalidRequestException(
                    "Invalid sort field '" + sortBy + "'. Allowed fields: " + ALLOWED_SORT_FIELDS
            );
        }
        Sort sort = singleFieldSort(field, parseSortDirection(sortDir));
        Specification<Candidate> spec = CandidateSpecifications.matching(criteria);

        StringBuilder sb = new StringBuilder(4096);
        sb.append("firstName,lastName,email,phone,currentTitle,currentCompany,")
                .append("yearsExperience,status,currentDepartmentCode,resumeUrl,notes,skills\r\n");

        int exported = 0;
        int page = 0;
        while (exported < MAX_EXPORT_ROWS) {
            int remaining = MAX_EXPORT_ROWS - exported;
            int batchSize = Math.min(EXPORT_BATCH_SIZE, remaining);
            Page<Candidate> batch = candidateRepository.findAll(spec, PageRequest.of(page, batchSize, sort));
            for (Candidate c : batch.getContent()) {
                String deptCode = c.getCurrentDepartment() != null ? c.getCurrentDepartment().getCode() : "";
                String skillsJoined = c.getSkills().stream()
                        .map(Skill::getName)
                        .sorted(String::compareToIgnoreCase)
                        .collect(java.util.stream.Collectors.joining(";"));

                sb.append(csvEscape(c.getFirstName(), true)).append(',')
                        .append(csvEscape(c.getLastName(), true)).append(',')
                        .append(csvEscape(c.getEmail(), true)).append(',')
                        .append(csvEscape(c.getPhone(), false)).append(',')
                        .append(csvEscape(c.getCurrentTitle(), true)).append(',')
                        .append(csvEscape(c.getCurrentCompany(), true)).append(',')
                        .append(c.getYearsExperience() != null ? c.getYearsExperience().toPlainString() : "0.0").append(',')
                        .append(c.getStatus().name()).append(',')
                        .append(csvEscape(deptCode, true)).append(',')
                        .append(csvEscape(c.getResumeUrl(), true)).append(',')
                        .append(csvEscape(c.getNotes(), true)).append(',')
                        .append(csvEscape(skillsJoined, true))
                        .append("\r\n");
                exported++;
            }
            if (!batch.hasNext()) {
                break;
            }
            page++;
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String csvEscape(String raw, boolean guardFormula) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String value = raw;
        if (guardFormula) {
            char first = value.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                value = "'" + value;
            }
        }
        boolean needsQuotes = value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0;
        if (needsQuotes) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = SKILLS_CACHE)
    public List<String> listAllSkills() {
        return skillRepository.findAllByOrderByNormalizedNameAsc().stream()
                .map(Skill::getName)
                .toList();
    }

    private void enforceFilterAccessControl(CandidateSearchCriteria criteria) {
        boolean hasSalaryRange = criteria.minSalary() != null || criteria.maxSalary() != null;
        if (hasSalaryRange && !SecurityUtils.canViewCompensation()) {
            throw new AccessDeniedException("Only HR or ADMIN roles may filter by salary.");
        }
        if (criteria.dynamicFilters() != null) {
            for (FilterCondition condition : criteria.dynamicFilters()) {
                if (condition == null) {
                    continue;
                }
                CandidateFilterField field = CandidateFilterField.resolve(condition.columnName());
                if (field.isRequiresCompensationRole() && !SecurityUtils.canViewCompensation()) {
                    throw new AccessDeniedException("Only HR or ADMIN roles may filter by compensation fields.");
                }
                if (field.isRequiresFullAddressRole() && !SecurityUtils.canViewFullAddress()) {
                    throw new AccessDeniedException("Only HR or ADMIN roles may filter by full residential address fields.");
                }
            }
        }
    }

    private Department resolveDepartment(String departmentCode) {
        if (departmentCode == null || departmentCode.isBlank()) {
            return null;
        }
        String normalized = Department.normalizeCode(departmentCode);
        return departmentRepository.findByCodeIgnoreCase(normalized)
                .orElseThrow(() -> new ResourceNotFoundException("Department not found with code: " + normalized));
    }

    private void verifyExpectedVersion(Candidate candidate, Long expectedVersion) {
        if (expectedVersion != null && !Objects.equals(candidate.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Candidate.class, candidate.getId());
        }
    }

    private void validateSearchGuardrails(CandidateSearchCriteria criteria) {
        if (criteria.query() != null && criteria.query().trim().length() > MAX_QUERY_LENGTH) {
            throw new InvalidRequestException("Search query must be at most " + MAX_QUERY_LENGTH + " characters.");
        }
        if (criteria.skills() != null && criteria.skills().size() > MAX_SKILL_FILTERS) {
            throw new InvalidRequestException("At most " + MAX_SKILL_FILTERS + " skill filters may be combined.");
        }
        if (criteria.dynamicFilters() != null && criteria.dynamicFilters().size() > MAX_DYNAMIC_FILTERS) {
            throw new InvalidRequestException("At most " + MAX_DYNAMIC_FILTERS + " dynamic filters may be combined.");
        }
    }

    private void ensureEmailAvailableForCreate(String normalizedEmail) {
        Optional<CandidateRepository.EmailConflictView> existing =
                candidateRepository.findEmailConflictByEmail(normalizedEmail);
        if (existing.isPresent()) {
            CandidateRepository.EmailConflictView match = existing.get();
            if (match.archived()) {
                throw new DuplicateResourceException(
                        "Email '" + normalizedEmail + "' belongs to an archived candidate (id: "
                                + match.id() + "). Restore that record instead of creating a duplicate."
                );
            }
            throw new DuplicateResourceException("A candidate already exists with email: " + normalizedEmail);
        }
    }

    private Set<Skill> resolveSkills(List<String> rawSkills) {
        if (rawSkills == null || rawSkills.isEmpty()) {
            return Set.of();
        }

        Map<String, String> requestedByNormalized = new LinkedHashMap<>();
        for (String raw : rawSkills) {
            if (raw != null && !raw.isBlank()) {
                String trimmed = raw.trim();
                requestedByNormalized.putIfAbsent(Skill.normalize(trimmed), trimmed);
            }
        }
        if (requestedByNormalized.isEmpty()) {
            return Set.of();
        }

        List<Skill> existingSkills = skillRepository.findByNormalizedNameIn(requestedByNormalized.keySet());
        Map<String, Skill> existingByNormalized = new LinkedHashMap<>();
        for (Skill skill : existingSkills) {
            existingByNormalized.put(skill.getNormalizedName(), skill);
        }

        // Sort missing skills alphabetically by normalized_name so concurrent transactions
        // acquire unique-index locks in deterministic order and avoid InnoDB deadlocks.
        Map<String, String> toCreate = new TreeMap<>();
        for (Map.Entry<String, String> entry : requestedByNormalized.entrySet()) {
            if (!existingByNormalized.containsKey(entry.getKey())) {
                toCreate.put(entry.getKey(), entry.getValue());
            }
        }

        if (!toCreate.isEmpty()) {
            int insertedCount = 0;
            for (Map.Entry<String, String> entry : toCreate.entrySet()) {
                insertedCount += skillRepository.insertIgnore(entry.getValue(), entry.getKey());
            }

            // Current read bypasses MySQL REPEATABLE READ snapshots so skills committed by a
            // racing transaction are still resolved cleanly on the same connection.
            List<Skill> resolvedMissing = skillRepository.findByNormalizedNameInForShare(toCreate.keySet());
            for (Skill skill : resolvedMissing) {
                existingByNormalized.put(skill.getNormalizedName(), skill);
            }

            if (insertedCount > 0) {
                evictSkillsCache();
            }
        }

        Set<Skill> resolved = new LinkedHashSet<>();
        for (String key : requestedByNormalized.keySet()) {
            Skill skill = existingByNormalized.get(key);
            if (skill == null) {
                throw new IllegalStateException("Failed to resolve skill with normalized name: " + key);
            }
            resolved.add(skill);
        }
        return resolved;
    }

    private void evictSkillsCache() {
        Cache cache = cacheManager.getCache(SKILLS_CACHE);
        if (cache != null) {
            cache.clear();
        }
    }

    private Sort singleFieldSort(String field, Sort.Direction direction) {
        // Tie-breaker matches primary direction so MySQL can perform a single-direction index scan.
        return "id".equals(field)
                ? Sort.by(direction, "id")
                : Sort.by(direction, field).and(Sort.by(direction, "id"));
    }

    private Sort buildMultiSort(List<SortClause> sortClauses) {
        if (sortClauses == null || sortClauses.isEmpty()) {
            return singleFieldSort("updatedAt", Sort.Direction.DESC);
        }
        if (sortClauses.size() > MAX_SORT_CLAUSES) {
            throw new InvalidRequestException("At most " + MAX_SORT_CLAUSES + " sort clauses are allowed.");
        }
        List<Sort.Order> orders = new ArrayList<>();
        for (SortClause clause : sortClauses) {
            String field = resolveSortableField(clause.field());
            if (!ALLOWED_SORT_FIELDS.contains(field)) {
                throw new InvalidRequestException(
                        "Invalid sort field '" + clause.field() + "'. Allowed fields: " + ALLOWED_SORT_FIELDS
                );
            }
            orders.add(new Sort.Order(parseSortDirection(clause.direction()), field));
        }
        orders.add(new Sort.Order(orders.get(0).getDirection(), "id"));
        return Sort.by(orders);
    }

    private String resolveSortableField(String rawField) {
        if (rawField == null || rawField.isBlank()) {
            throw new InvalidRequestException("Sort field must not be blank.");
        }
        String trimmed = rawField.trim();
        if (ALLOWED_SORT_FIELDS.contains(trimmed)) {
            return trimmed;
        }
        try {
            CandidateFilterField resolved = CandidateFilterField.resolve(trimmed);
            return resolved.getAttributeName();
        } catch (InvalidRequestException ex) {
            throw new InvalidRequestException(
                    "Invalid sort field '" + rawField + "'. Allowed fields: " + ALLOWED_SORT_FIELDS
            );
        }
    }

    private Pageable buildPageableWithSort(int page, int size, Sort sort) {
        if (page < 0) {
            throw new InvalidRequestException("Page index must be 0 or greater.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        long offset = (long) page * size;
        if (offset > MAX_OFFSET) {
            throw new InvalidRequestException(
                    "Offset pagination is capped at " + MAX_OFFSET
                            + " rows. Pass the returned 'cursor' value to traverse deeper."
            );
        }
        return PageRequest.of(page, size, sort);
    }

    private Sort.Direction parseSortDirection(String sortDir) {
        if (sortDir == null || sortDir.isBlank()) {
            return Sort.Direction.DESC;
        }
        String normalized = sortDir.trim().toUpperCase(Locale.ROOT);
        if ("ASC".equals(normalized)) {
            return Sort.Direction.ASC;
        }
        if ("DESC".equals(normalized)) {
            return Sort.Direction.DESC;
        }
        throw new InvalidRequestException("Invalid sortDir '" + sortDir + "'. Allowed values: asc, desc.");
    }

    private void validateRanges(BigDecimal min, BigDecimal max, String label) {
        if (min != null && min.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidRequestException("Minimum " + label + " cannot be negative.");
        }
        if (max != null && max.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidRequestException("Maximum " + label + " cannot be negative.");
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new InvalidRequestException("Minimum " + label + " cannot exceed maximum " + label + ".");
        }
    }

    private String encodeCursor(String sortField, Sort.Direction direction, Candidate candidate) {
        String value = extractSortValue(sortField, candidate);
        CursorToken token = new CursorToken(sortField, direction.name(), value, candidate.getId());
        try {
            byte[] json = CURSOR_MAPPER.writeValueAsBytes(token);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to encode pagination cursor.", ex);
        }
    }

    private CursorToken decodeCursor(String rawCursor) {
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(rawCursor.trim());
            CursorToken token = CURSOR_MAPPER.readValue(decoded, CursorToken.class);
            if (token.field() == null || token.direction() == null || token.id() == null || token.value() == null) {
                throw new InvalidRequestException("Invalid cursor format.");
            }
            return token;
        } catch (IllegalArgumentException | java.io.IOException ex) {
            throw new InvalidRequestException("Invalid cursor value.");
        }
    }

    private String extractSortValue(String sortField, Candidate candidate) {
        return switch (sortField) {
            case "id" -> candidate.getId().toString();
            case "updatedAt" -> candidate.getUpdatedAt().toString();
            case "createdAt" -> candidate.getCreatedAt().toString();
            case "yearsExperience" -> candidate.getYearsExperience().toPlainString();
            case "status" -> candidate.getStatus().name();
            case "firstName" -> candidate.getFirstName();
            case "lastName" -> candidate.getLastName();
            case "email" -> candidate.getEmail();
            default -> throw new InvalidRequestException(
                    "Cursor pagination is not supported for sort field '" + sortField + "'."
            );
        };
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record CursorToken(String field, String direction, String value, Long id) {
    }
}
