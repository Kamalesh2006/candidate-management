package com.example.candidates.controller.candidate;

import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.dto.candidate.CandidateBulkActionRequest;
import com.example.candidates.dto.candidate.CandidateBulkActionResponse;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.dto.candidate.CandidateResponse;
import com.example.candidates.dto.filter.CandidateSearchCriteria;
import com.example.candidates.dto.filter.CandidateSearchRequest;
import com.example.candidates.dto.candidate.CandidateStatusUpdateRequest;
import com.example.candidates.dto.common.CursorPageResponse;
import com.example.candidates.dto.filter.FilterCondition;
import com.example.candidates.dto.common.PageResponse;
import com.example.candidates.service.candidate.CandidateService;
import com.example.candidates.service.idempotency.IdempotencyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Candidates", description = "Create, view, update, archive, restore, search, and filter candidates")
public class CandidateController {

    private static final String CREATE_CANDIDATE_ENDPOINT = "POST:/api/v1/candidates";

    private final CandidateService candidateService;
    private final IdempotencyService idempotencyService;

    public CandidateController(CandidateService candidateService, IdempotencyService idempotencyService) {
        this.candidateService = candidateService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping("/candidates")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(
            summary = "Create a new candidate (HR / ADMIN / RECRUITER)",
            parameters = {
                    @Parameter(
                            name = IdempotencyService.HEADER_NAME,
                            in = ParameterIn.HEADER,
                            description = "Optional client-generated unique key (e.g. UUID) so retries after network "
                                    + "timeouts replay the original 201 Created response instead of returning 409 Conflict.",
                            required = false
                    )
            }
    )
    public ResponseEntity<CandidateResponse> create(
            @RequestHeader(value = IdempotencyService.HEADER_NAME, required = false) String idempotencyKey,
            @Valid @RequestBody CandidateRequest request
    ) {
        CandidateResponse created;
        boolean replayed = false;

        if (idempotencyKey != null) {
            IdempotencyService.IdempotencyResult<CandidateResponse> result = idempotencyService.execute(
                    idempotencyKey,
                    CREATE_CANDIDATE_ENDPOINT,
                    request,
                    () -> candidateService.create(request),
                    CandidateResponse::id,
                    id -> candidateService.getById(id, true)
            );
            created = result.body();
            replayed = result.replayed();
        } else {
            created = candidateService.create(request);
        }

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();
        ResponseEntity.BodyBuilder response = ResponseEntity.created(location);
        if (replayed) {
            response.header(IdempotencyService.REPLAYED_HEADER, "true");
        }
        return response.body(created);
    }

    @Deprecated
    @GetMapping("/candidates/cursor")
    @Operation(
            summary = "Deprecated alias for cursor pagination (use GET /api/v1/candidates?cursor=... instead)",
            deprecated = true
    )
    public CursorPageResponse<CandidateResponse> listByCursor(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size
    ) {
        return candidateService.listByCursor(cursor, size);
    }

    @GetMapping("/candidates/{id}")
    @Operation(summary = "View a candidate by ID")
    public CandidateResponse getById(
            @PathVariable Long id,
            @RequestParam(defaultValue = "false") boolean includeArchived
    ) {
        return candidateService.getById(id, includeArchived);
    }

    @GetMapping("/candidates")
    @Operation(
            summary = "List, search, filter (via filterBy JSON array), sort, and paginate candidates",
            parameters = {
                    @Parameter(
                            name = "filterBy",
                            in = ParameterIn.QUERY,
                            description = "JSON array of filter conditions (also accepts single JSON object or compact 'columnName:operation:value'). "
                                    + "Keys: columnName (or filterBy/field), operation (=, !=, contains, in, >, >=, <, <=), value. "
                                    + "Columns: status, department (currentDepartment), previousDepartment, skills, city, "
                                    + "country, workMode, yearsExperience, currentTitle, currentCompany, email, firstName, lastName, "
                                    + "archived, plus HR/ADMIN-only expectedSalary, currentSalary, addressLine, postalCode.",
                            example = "[{\"filterBy\":\"department\",\"operation\":\"IN\",\"value\":[\"ENG\",\"PLATFORM\"]}]",
                            schema = @Schema(type = "string")
                    )
            }
    )
    public PageResponse<CandidateResponse> search(
            @RequestParam(name = "q", required = false) String query,
            HttpServletRequest servletRequest,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "updatedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir
    ) {
        // Read raw parameter values so commas inside JSON arrays or IN values are never split by Spring.
        List<FilterCondition> dynamicFilters = candidateService.parseFilterByParams(
                servletRequest.getParameterValues("filterBy")
        );
        CandidateSearchCriteria criteria = new CandidateSearchCriteria(
                query,
                Set.of(),
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                false,
                dynamicFilters
        );
        return candidateService.search(criteria, page, size, sortBy, sortDir, cursor);
    }

    @PostMapping("/candidates/search")
    @Operation(summary = "Structured candidate search with filterBy array, multi-field sorting, and pagination")
    public PageResponse<CandidateResponse> searchStructured(
            @Valid @RequestBody CandidateSearchRequest request
    ) {
        return candidateService.searchStructured(request);
    }

    @PutMapping("/candidates/{id}")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Update candidate details and skills (HR / ADMIN / RECRUITER)")
    public CandidateResponse update(@PathVariable Long id, @Valid @RequestBody CandidateRequest request) {
        return candidateService.update(id, request);
    }

    @PatchMapping("/candidates/{id}/status")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Update only a candidate's pipeline status (HR / ADMIN / RECRUITER)")
    public CandidateResponse updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody CandidateStatusUpdateRequest request
    ) {
        return candidateService.updateStatus(id, request.status(), request.expectedVersion());
    }

    @DeleteMapping("/candidates/{id}")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Soft-delete (archive) a candidate (HR / ADMIN only)")
    public ResponseEntity<Void> archive(@PathVariable Long id) {
        candidateService.archive(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/candidates/{id}/restore")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Restore an archived candidate (HR / ADMIN only)")
    public CandidateResponse restore(@PathVariable Long id) {
        return candidateService.restore(id);
    }

    @PostMapping("/candidates/bulk-delete")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Soft-delete (archive) up to 100 candidates in one request (HR / ADMIN only)")
    public CandidateBulkActionResponse bulkArchive(@Valid @RequestBody CandidateBulkActionRequest request) {
        return candidateService.bulkArchive(request.ids());
    }

    @PostMapping("/candidates/bulk-restore")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Restore up to 100 archived candidates in one request (HR / ADMIN only)")
    public CandidateBulkActionResponse bulkRestore(@Valid @RequestBody CandidateBulkActionRequest request) {
        return candidateService.bulkRestore(request.ids());
    }

    @GetMapping("/candidates/export")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Export matching candidates as a UTF-8 CSV file (HR / ADMIN only)")
    public ResponseEntity<byte[]> exportCsv(
            @RequestParam(name = "q", required = false) String query,
            HttpServletRequest servletRequest,
            @RequestParam(defaultValue = "updatedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir
    ) {
        List<FilterCondition> dynamicFilters = candidateService.parseFilterByParams(
                servletRequest.getParameterValues("filterBy")
        );
        CandidateSearchCriteria criteria = new CandidateSearchCriteria(
                query,
                Set.of(),
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                false,
                dynamicFilters
        );
        byte[] csvBytes = candidateService.exportCsv(criteria, sortBy, sortDir);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"candidates.csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csvBytes);
    }

    @GetMapping("/skills")
    @Operation(summary = "List all registered skills for filtering")
    public List<String> listSkills() {
        return candidateService.listAllSkills();
    }
}
