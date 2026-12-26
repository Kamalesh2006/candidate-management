package com.example.candidates.service.search;

import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateWhereabouts;
import com.example.candidates.domain.department.CandidateDepartmentHistory;
import com.example.candidates.domain.search.CandidateSearchDocument;
import com.example.candidates.domain.skill.Skill;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.candidate.CandidateWhereaboutsRepository;
import com.example.candidates.repository.department.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.search.CandidateSearchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Builds and maintains the RBAC-safe Elasticsearch search projection from MySQL
 * (single source of truth). Never indexes salary, street address, phone, notes, or resume URL.
 */
@Service
@ConditionalOnProperty(name = "app.elasticsearch.enabled", havingValue = "true")
public class CandidateSearchIndexService {

    private static final Logger log = LoggerFactory.getLogger(CandidateSearchIndexService.class);
    private static final int REINDEX_BATCH_SIZE = 100;

    private final CandidateRepository candidateRepository;
    private final CandidateWhereaboutsRepository whereaboutsRepository;
    private final CandidateDepartmentHistoryRepository departmentHistoryRepository;
    private final CandidateSearchRepository searchRepository;

    public CandidateSearchIndexService(
            CandidateRepository candidateRepository,
            CandidateWhereaboutsRepository whereaboutsRepository,
            CandidateDepartmentHistoryRepository departmentHistoryRepository,
            CandidateSearchRepository searchRepository
    ) {
        this.candidateRepository = candidateRepository;
        this.whereaboutsRepository = whereaboutsRepository;
        this.departmentHistoryRepository = departmentHistoryRepository;
        this.searchRepository = searchRepository;
    }

    @Transactional(readOnly = true)
    public void indexCandidate(Long candidateId) {
        Optional<Candidate> found = candidateRepository.findWithSkillsById(candidateId);
        if (found.isEmpty() || found.get().isArchived()) {
            searchRepository.deleteById(candidateId);
            log.debug("ES_REMOVED candidateId={}", candidateId);
            return;
        }

        CandidateSearchDocument doc = toDocument(found.get());
        searchRepository.save(doc);
        log.debug("ES_INDEXED candidateId={} skills={}", candidateId, doc.skills().size());
    }

    public void removeCandidate(Long candidateId) {
        searchRepository.deleteById(candidateId);
        log.debug("ES_REMOVED candidateId={}", candidateId);
    }

    /**
     * Backfills all active candidates from MySQL into Elasticsearch in bounded batches.
     */
    @Transactional(readOnly = true)
    public long reindexAllActive() {
        long indexed = 0;
        int pageNum = 0;
        Page<Candidate> page;
        do {
            page = candidateRepository.findAll(
                    (root, query, cb) -> cb.isFalse(root.get("archived")),
                    PageRequest.of(pageNum, REINDEX_BATCH_SIZE, Sort.by(Sort.Direction.ASC, "id"))
            );
            List<CandidateSearchDocument> batch = page.getContent().stream()
                    .map(this::toDocument)
                    .toList();
            if (!batch.isEmpty()) {
                searchRepository.saveAll(batch);
                indexed += batch.size();
            }
            pageNum++;
        } while (page.hasNext());

        log.info("ES_REINDEX_COMPLETE indexed={}", indexed);
        return indexed;
    }

    CandidateSearchDocument toDocument(Candidate candidate) {
        Long candidateId = candidate.getId();
        Optional<CandidateWhereabouts> whereabouts = whereaboutsRepository.findById(candidateId);

        List<String> previousDepartments = departmentHistoryRepository
                .findByCandidateIdOrderByStartDateDescIdDesc(candidateId).stream()
                .filter(h -> h.getEndDate() != null && h.getDepartment() != null)
                .map(CandidateDepartmentHistory::getDepartment)
                .map(d -> d.getCode())
                .distinct()
                .toList();

        List<String> skills = candidate.getSkills().stream()
                .map(Skill::getNormalizedName)
                .sorted()
                .toList();

        String deptCode = candidate.getCurrentDepartment() != null
                ? candidate.getCurrentDepartment().getCode()
                : null;
        String deptName = candidate.getCurrentDepartment() != null
                ? candidate.getCurrentDepartment().getName()
                : null;

        String city = whereabouts.map(CandidateWhereabouts::getCity).orElse(null);
        String country = whereabouts.map(CandidateWhereabouts::getCountry).orElse(null);
        String workMode = whereabouts.map(CandidateWhereabouts::getWorkMode)
                .map(Enum::name)
                .orElse(null);

        Double yearsExperience = candidate.getYearsExperience() != null
                ? candidate.getYearsExperience().doubleValue()
                : null;

        return new CandidateSearchDocument(
                candidateId,
                candidate.getFirstName(),
                candidate.getLastName(),
                candidate.getFirstName() + " " + candidate.getLastName(),
                candidate.getEmail(),
                candidate.getCurrentTitle(),
                candidate.getCurrentCompany(),
                yearsExperience,
                candidate.getStatus().name(),
                deptCode,
                deptName,
                previousDepartments,
                skills,
                city,
                country,
                workMode,
                candidate.isArchived(),
                candidate.getCreatedAt(),
                candidate.getUpdatedAt()
        );
    }
}
