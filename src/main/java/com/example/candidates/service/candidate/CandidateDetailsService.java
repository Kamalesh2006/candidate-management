package com.example.candidates.service.candidate;

import com.example.candidates.config.cache.RedisCacheConfig;
import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateCompensation;
import com.example.candidates.domain.department.CandidateDepartmentHistory;
import com.example.candidates.domain.candidate.CandidateWhereabouts;
import com.example.candidates.domain.department.Department;
import com.example.candidates.dto.candidate.CandidateCompensationRequest;
import com.example.candidates.dto.candidate.CandidateCompensationResponse;
import com.example.candidates.dto.candidate.CandidateWhereaboutsRequest;
import com.example.candidates.dto.candidate.CandidateWhereaboutsResponse;
import com.example.candidates.dto.department.DepartmentHistoryResponse;
import com.example.candidates.dto.department.DepartmentRequest;
import com.example.candidates.dto.department.DepartmentResponse;
import com.example.candidates.dto.department.DepartmentTransferRequest;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.exception.domain.DuplicateResourceException;
import com.example.candidates.exception.domain.ResourceNotFoundException;
import com.example.candidates.repository.candidate.CandidateCompensationRepository;
import com.example.candidates.repository.department.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.candidate.CandidateWhereaboutsRepository;
import com.example.candidates.repository.department.DepartmentRepository;
import com.example.candidates.security.rbac.SecurityUtils;
import com.example.candidates.service.messaging.OutboxService;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * Manages segregated candidate sub-domains (whereabouts, compensation, departments, and
 * transfer history) with method-level RBAC defense-in-depth.
 */
@Service
public class CandidateDetailsService {

    private final CandidateRepository candidateRepository;
    private final DepartmentRepository departmentRepository;
    private final CandidateWhereaboutsRepository whereaboutsRepository;
    private final CandidateCompensationRepository compensationRepository;
    private final CandidateDepartmentHistoryRepository departmentHistoryRepository;
    private final OutboxService outboxService;

    public CandidateDetailsService(
            CandidateRepository candidateRepository,
            DepartmentRepository departmentRepository,
            CandidateWhereaboutsRepository whereaboutsRepository,
            CandidateCompensationRepository compensationRepository,
            CandidateDepartmentHistoryRepository departmentHistoryRepository,
            OutboxService outboxService
    ) {
        this.candidateRepository = candidateRepository;
        this.departmentRepository = departmentRepository;
        this.whereaboutsRepository = whereaboutsRepository;
        this.compensationRepository = compensationRepository;
        this.departmentHistoryRepository = departmentHistoryRepository;
        this.outboxService = outboxService;
    }

    // Intentionally NOT cached: response varies by role (full address for HR/ADMIN vs. redacted for RECRUITER).
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    public CandidateWhereaboutsResponse getWhereabouts(Long candidateId) {
        ensureCandidateExists(candidateId);
        CandidateWhereabouts entity = whereaboutsRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Whereabouts not recorded for candidate id: " + candidateId));
        return CandidateWhereaboutsResponse.from(entity, SecurityUtils.canViewFullAddress());
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    public CandidateWhereaboutsResponse upsertWhereabouts(Long candidateId, CandidateWhereaboutsRequest request) {
        Candidate candidate = findCandidate(candidateId);
        CandidateWhereabouts entity = whereaboutsRepository.findById(candidateId)
                .orElseGet(() -> new CandidateWhereabouts(candidate));

        boolean includeFullAddress = SecurityUtils.canViewFullAddress();
        // Recruiters may update city/country/workMode/preferredLocation without overwriting HR-only street fields.
        String nextAddressLine = includeFullAddress ? trimToNull(request.addressLine()) : entity.getAddressLine();
        String nextState = includeFullAddress ? trimToNull(request.state()) : entity.getState();
        String nextPostalCode = includeFullAddress ? trimToNull(request.postalCode()) : entity.getPostalCode();

        entity.update(
                nextAddressLine,
                trimToNull(request.city()),
                nextState,
                trimToNull(request.country()),
                nextPostalCode,
                request.workMode(),
                trimToNull(request.preferredLocation())
        );
        CandidateWhereabouts saved = whereaboutsRepository.save(entity);
        // Keep Elasticsearch city/country/workMode projection synced without indexing street address.
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_UPDATED, candidateId);
        return CandidateWhereaboutsResponse.from(saved, includeFullAddress);
    }

    // Intentionally NOT cached: strictly restricted salary/compensation data.
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public CandidateCompensationResponse getCompensation(Long candidateId) {
        ensureCandidateExists(candidateId);
        CandidateCompensation entity = compensationRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Compensation not recorded for candidate id: " + candidateId));
        return CandidateCompensationResponse.from(entity);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    public CandidateCompensationResponse upsertCompensation(Long candidateId, CandidateCompensationRequest request) {
        Candidate candidate = findCandidate(candidateId);
        CandidateCompensation entity = compensationRepository.findById(candidateId)
                .orElseGet(() -> new CandidateCompensation(candidate));

        entity.update(
                request.currentSalary(),
                request.expectedSalary(),
                request.currency(),
                request.noticePeriodDays()
        );
        return CandidateCompensationResponse.from(compensationRepository.save(entity));
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.DEPARTMENT_HISTORY_CACHE, key = "#candidateId")
    public List<DepartmentHistoryResponse> getDepartmentHistory(Long candidateId) {
        ensureCandidateExists(candidateId);
        return departmentHistoryRepository.findByCandidateIdOrderByStartDateDescIdDesc(candidateId).stream()
                .map(DepartmentHistoryResponse::from)
                .toList();
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#candidateId"),
            @CacheEvict(cacheNames = RedisCacheConfig.DEPARTMENT_HISTORY_CACHE, key = "#candidateId")
    })
    public DepartmentHistoryResponse transferDepartment(Long candidateId, DepartmentTransferRequest request) {
        Candidate candidate = candidateRepository.findById(candidateId)
                .filter(c -> !c.isArchived())
                .orElseThrow(() -> new ResourceNotFoundException("Active candidate not found with id: " + candidateId));

        String normalizedCode = Department.normalizeCode(request.departmentCode());
        Department targetDepartment = departmentRepository.findByCodeIgnoreCase(normalizedCode)
                .orElseThrow(() -> new ResourceNotFoundException("Department not found with code: " + normalizedCode));

        LocalDate effectiveDate = request.effectiveDate() != null ? request.effectiveDate() : LocalDate.now();

        departmentHistoryRepository.findFirstByCandidateIdAndEndDateIsNullOrderByStartDateDesc(candidateId)
                .ifPresent(active -> {
                    active.closeOn(effectiveDate.minusDays(1));
                    departmentHistoryRepository.save(active);
                });

        candidate.assignDepartment(targetDepartment);
        candidateRepository.save(candidate);

        String roleTitle = trimToNull(request.roleTitle());
        CandidateDepartmentHistory next = new CandidateDepartmentHistory(
                candidate,
                targetDepartment,
                roleTitle != null ? roleTitle : candidate.getCurrentTitle(),
                effectiveDate,
                trimToNull(request.notes())
        );
        CandidateDepartmentHistory saved = departmentHistoryRepository.save(next);
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_UPDATED, candidateId);
        return DepartmentHistoryResponse.from(saved);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.DEPARTMENTS_CACHE)
    public List<DepartmentResponse> listDepartments() {
        return departmentRepository.findAllByOrderByNameAsc().stream()
                .map(DepartmentResponse::from)
                .toList();
    }

    @Transactional
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.DEPARTMENTS_CACHE, allEntries = true)
    public DepartmentResponse createDepartment(DepartmentRequest request) {
        String normalizedCode = Department.normalizeCode(request.code());
        if (departmentRepository.existsByCodeIgnoreCase(normalizedCode)) {
            throw new DuplicateResourceException("Department already exists with code: " + normalizedCode);
        }
        Department saved = departmentRepository.save(
                new Department(normalizedCode, request.name(), trimToNull(request.description()))
        );
        return DepartmentResponse.from(saved);
    }

    private Candidate findCandidate(Long candidateId) {
        return candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found with id: " + candidateId));
    }

    private void ensureCandidateExists(Long candidateId) {
        if (!candidateRepository.existsById(candidateId)) {
            throw new ResourceNotFoundException("Candidate not found with id: " + candidateId);
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
