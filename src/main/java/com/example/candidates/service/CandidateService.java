package com.example.candidates.service;

import com.example.candidates.config.CacheConfig;
import com.example.candidates.domain.Candidate;
import com.example.candidates.domain.CandidateDepartmentHistory;
import com.example.candidates.domain.CandidateStatus;
import com.example.candidates.domain.Department;
import com.example.candidates.domain.Skill;
import com.example.candidates.dto.CandidateRequest;
import com.example.candidates.dto.CandidateResponse;
import com.example.candidates.dto.CandidateSearchCriteria;
import com.example.candidates.dto.CandidateSearchRequest;
import com.example.candidates.dto.CursorPageResponse;
import com.example.candidates.dto.FilterCondition;
import com.example.candidates.dto.FilterOperator;
import com.example.candidates.dto.PageResponse;
import com.example.candidates.dto.SortClause;
import com.example.candidates.exception.DuplicateResourceException;
import com.example.candidates.exception.InvalidRequestException;
import com.example.candidates.exception.ResourceNotFoundException;
import com.example.candidates.repository.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.CandidateFilterField;
import com.example.candidates.repository.CandidateRepository;
import com.example.candidates.repository.CandidateSpecifications;
import com.example.candidates.repository.DepartmentRepository;
import com.example.candidates.repository.SkillRepository;
import com.example.candidates.security.SecurityUtils;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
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

@Service
public class CandidateService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
    public static final int MAX_OFFSET = 10_000;
    public static final int MAX_QUERY_LENGTH = 100;
    public static final int MAX_SKILL_FILTERS = 10;
    public static final int MAX_DYNAMIC_FILTERS = 15;
    public static final int MAX_SORT_CLAUSES = 3;
    public static final String SKILLS_CACHE = CacheConfig.SKILLS_CACHE;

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

    private final CandidateRepository candidateRepository;
    private final SkillRepository skillRepository;
    private final DepartmentRepository departmentRepository;
    private final CandidateDepartmentHistoryRepository departmentHistoryRepository;
    private final CacheManager cacheManager;

    public CandidateService(
            CandidateRepository candidateRepository,
            SkillRepository skillRepository,
            DepartmentRepository departmentRepository,
            CandidateDepartmentHistoryRepository departmentHistoryRepository,
            CacheManager cacheManager
    ) {
        this.candidateRepository = candidateRepository;
        this.skillRepository = skillRepository;
        this.departmentRepository = departmentRepository;
        this.departmentHistoryRepository = departmentHistoryRepository;
        this.cacheManager = cacheManager;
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
                request.yearsExperience(),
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
        return CandidateResponse.from(saved);
    }

    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = CacheConfig.CANDIDATES_CACHE,
            key = "#id",
            condition = "!#includeArchived",
            unless = "#result == null || #result.archived()"
    )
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
        validateSearchGuardrails(criteria);
        enforceFilterAccessControl(criteria);
        validateRanges(criteria.minExperience(), criteria.maxExperience(), "experience");
        validateRanges(criteria.minSalary(), criteria.maxSalary(), "salary");

        Pageable pageable = buildPageable(page, size, sortBy, sortDir);
        Page<Candidate> result = candidateRepository.findAll(CandidateSpecifications.matching(criteria), pageable);
        return PageResponse.from(result, CandidateResponse::from);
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
        Sort sort = buildMultiSort(request.sort());
        Pageable pageable = buildPageableWithSort(page, size, sort);

        Page<Candidate> result = candidateRepository.findAll(CandidateSpecifications.matching(criteria), pageable);
        return PageResponse.from(result, CandidateResponse::from);
    }

    public List<FilterCondition> parseFilterByParams(String[] rawFilters) {
        if (rawFilters == null || rawFilters.length == 0) {
            return List.of();
        }
        if (rawFilters.length > MAX_DYNAMIC_FILTERS) {
            throw new InvalidRequestException("At most " + MAX_DYNAMIC_FILTERS + " filterBy parameters are allowed.");
        }
        List<FilterCondition> parsed = new ArrayList<>(rawFilters.length);
        for (String raw : rawFilters) {
            if (raw == null || raw.isBlank()) {
                throw new InvalidRequestException("filterBy parameter must not be blank. Expected 'columnName:operation:value'.");
            }
            String[] parts = raw.split(":", 3);
            if (parts.length < 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
                throw new InvalidRequestException(
                        "Invalid filterBy expression. Expected 'columnName:operation:value'."
                );
            }
            FilterOperator operator = FilterOperator.parse(parts[1]);
            parsed.add(new FilterCondition(parts[0].trim(), operator, parts[2].trim()));
        }
        return parsed;
    }

    @Transactional(readOnly = true)
    public CursorPageResponse<CandidateResponse> listByCursor(String cursor, int size) {
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }

        Pageable fetchLimit = PageRequest.of(0, size + 1);
        List<Candidate> fetched;
        if (cursor == null || cursor.isBlank()) {
            fetched = candidateRepository.findActiveFirstPage(fetchLimit);
        } else {
            CursorToken token = decodeCursor(cursor);
            fetched = candidateRepository.findActiveAfterCursor(token.updatedAt(), token.id(), fetchLimit);
        }

        boolean hasMore = fetched.size() > size;
        List<Candidate> pageSlice = hasMore ? fetched.subList(0, size) : fetched;
        List<CandidateResponse> items = pageSlice.stream().map(CandidateResponse::from).toList();

        String nextCursor = null;
        if (hasMore && !pageSlice.isEmpty()) {
            Candidate last = pageSlice.get(pageSlice.size() - 1);
            nextCursor = encodeCursor(last.getUpdatedAt(), last.getId());
        }
        return new CursorPageResponse<>(items, items.size(), nextCursor, hasMore);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @CacheEvict(cacheNames = CacheConfig.CANDIDATES_CACHE, key = "#id")
    public CandidateResponse update(Long id, CandidateRequest request) {
        Candidate candidate = candidateRepository.findWithSkillsById(id)
                .filter(c -> !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Active candidate not found with id: " + id));
        verifyExpectedVersion(candidate, request.expectedVersion());

        String normalizedEmail = normalizeEmail(request.email());
        if (candidateRepository.existsByEmailIgnoreCaseAndIdNot(normalizedEmail, id)) {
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
                request.yearsExperience(),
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
                evictDepartmentHistoryCache(id);
            }
        }

        candidate.replaceSkills(resolveSkills(request.skills()));
        Candidate saved = candidateRepository.saveAndFlush(candidate);
        return CandidateResponse.from(saved);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @CacheEvict(cacheNames = CacheConfig.CANDIDATES_CACHE, key = "#id")
    public CandidateResponse updateStatus(Long id, CandidateStatus status, Long expectedVersion) {
        Candidate candidate = candidateRepository.findWithSkillsById(id)
                .filter(c -> !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Active candidate not found with id: " + id));
        verifyExpectedVersion(candidate, expectedVersion);

        candidate.changeStatus(status);
        return CandidateResponse.from(candidateRepository.saveAndFlush(candidate));
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @CacheEvict(cacheNames = CacheConfig.CANDIDATES_CACHE, key = "#id")
    public void archive(Long id) {
        Candidate candidate = candidateRepository.findById(id)
                .filter(c -> !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Active candidate not found with id: " + id));
        candidate.archive();
        candidateRepository.save(candidate);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @CacheEvict(cacheNames = CacheConfig.CANDIDATES_CACHE, key = "#id")
    public CandidateResponse restore(Long id) {
        Candidate candidate = candidateRepository.findWithSkillsById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found with id: " + id));
        if (!candidate.isArchived()) {
            throw new InvalidRequestException("Candidate with id " + id + " is not archived.");
        }
        candidate.restore();
        return CandidateResponse.from(candidateRepository.saveAndFlush(candidate));
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = SKILLS_CACHE)
    public List<String> listAllSkills() {
        return skillRepository.findAllByOrderByNormalizedNameAsc().stream()
                .map(Skill::getName)
                .toList();
    }

    /**
     * Prevents unauthorized callers from inferring salary or residential street addresses
     * by probing range/equality filters on restricted tables.
     */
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
        Optional<Candidate> existing = candidateRepository.findByEmailIgnoreCase(normalizedEmail);
        if (existing.isPresent()) {
            Candidate match = existing.get();
            if (match.isArchived()) {
                throw new DuplicateResourceException(
                        "Email '" + normalizedEmail + "' belongs to an archived candidate (id: "
                                + match.getId() + "). Restore that record instead of creating a duplicate."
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

        List<Skill> toCreate = requestedByNormalized.entrySet().stream()
                .filter(entry -> !existingByNormalized.containsKey(entry.getKey()))
                .map(entry -> new Skill(entry.getValue()))
                .toList();

        if (!toCreate.isEmpty()) {
            List<Skill> created = skillRepository.saveAll(toCreate);
            for (Skill skill : created) {
                existingByNormalized.put(skill.getNormalizedName(), skill);
            }
            evictSkillsCache();
        }

        Set<Skill> resolved = new LinkedHashSet<>();
        for (String key : requestedByNormalized.keySet()) {
            resolved.add(existingByNormalized.get(key));
        }
        return resolved;
    }

    private void evictSkillsCache() {
        Cache cache = cacheManager.getCache(SKILLS_CACHE);
        if (cache != null) {
            cache.clear();
        }
    }

    private void evictDepartmentHistoryCache(Long candidateId) {
        Cache cache = cacheManager.getCache(CacheConfig.DEPARTMENT_HISTORY_CACHE);
        if (cache != null) {
            cache.evict(candidateId);
        }
    }

    private Pageable buildPageable(int page, int size, String sortBy, String sortDir) {
        String field = (sortBy == null || sortBy.isBlank()) ? "updatedAt" : resolveSortableField(sortBy);
        if (!ALLOWED_SORT_FIELDS.contains(field)) {
            throw new InvalidRequestException(
                    "Invalid sort field '" + sortBy + "'. Allowed fields: " + ALLOWED_SORT_FIELDS
            );
        }
        Sort.Direction direction = parseSortDirection(sortDir);
        Sort sort = Sort.by(direction, field).and(Sort.by(Sort.Direction.ASC, "id"));
        return buildPageableWithSort(page, size, sort);
    }

    private Sort buildMultiSort(List<SortClause> sortClauses) {
        if (sortClauses == null || sortClauses.isEmpty()) {
            return Sort.by(Sort.Direction.DESC, "updatedAt").and(Sort.by(Sort.Direction.ASC, "id"));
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
        orders.add(Sort.Order.asc("id"));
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
                            + " rows. Use GET /api/v1/candidates/cursor for deep traversal."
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

    private String encodeCursor(Instant updatedAt, Long id) {
        String raw = updatedAt.toString() + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private CursorToken decodeCursor(String cursor) {
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor.trim()), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\|");
            if (parts.length != 2) {
                throw new InvalidRequestException("Invalid cursor format.");
            }
            return new CursorToken(Instant.parse(parts[0]), Long.parseLong(parts[1]));
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            throw new InvalidRequestException("Invalid cursor value.");
        }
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

    private record CursorToken(Instant updatedAt, Long id) {
    }
}
