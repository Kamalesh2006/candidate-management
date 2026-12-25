package com.example.candidates.controller.candidate;

import com.example.candidates.dto.candidate.CandidateCompensationRequest;
import com.example.candidates.dto.candidate.CandidateCompensationResponse;
import com.example.candidates.dto.candidate.CandidateWhereaboutsRequest;
import com.example.candidates.dto.candidate.CandidateWhereaboutsResponse;
import com.example.candidates.dto.department.DepartmentHistoryResponse;
import com.example.candidates.dto.department.DepartmentTransferRequest;
import com.example.candidates.service.candidate.CandidateDetailsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/candidates/{candidateId}")
@Tag(name = "Candidate Details & History", description = "Role-restricted whereabouts, compensation, and department history")
public class CandidateDetailsController {

    private final CandidateDetailsService detailsService;

    public CandidateDetailsController(CandidateDetailsService detailsService) {
        this.detailsService = detailsService;
    }

    @GetMapping("/whereabouts")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "View candidate whereabouts (full street/postal address restricted to HR / ADMIN)")
    public CandidateWhereaboutsResponse getWhereabouts(@PathVariable Long candidateId) {
        return detailsService.getWhereabouts(candidateId);
    }

    @PutMapping("/whereabouts")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Create or update candidate whereabouts (full street/postal edits restricted to HR / ADMIN)")
    public CandidateWhereaboutsResponse upsertWhereabouts(
            @PathVariable Long candidateId,
            @Valid @RequestBody CandidateWhereaboutsRequest request
    ) {
        return detailsService.upsertWhereabouts(candidateId, request);
    }

    @GetMapping("/compensation")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "View candidate salary and notice period (HR / ADMIN only)")
    public CandidateCompensationResponse getCompensation(@PathVariable Long candidateId) {
        return detailsService.getCompensation(candidateId);
    }

    @PutMapping("/compensation")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Create or update candidate salary and notice period (HR / ADMIN only)")
    public CandidateCompensationResponse upsertCompensation(
            @PathVariable Long candidateId,
            @Valid @RequestBody CandidateCompensationRequest request
    ) {
        return detailsService.upsertCompensation(candidateId, request);
    }

    @GetMapping("/department-history")
    @Operation(summary = "View current and previous departments for a candidate")
    public List<DepartmentHistoryResponse> getDepartmentHistory(@PathVariable Long candidateId) {
        return detailsService.getDepartmentHistory(candidateId);
    }

    @PostMapping("/department-transfers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Transfer candidate to a department and close previous active assignment")
    public DepartmentHistoryResponse transferDepartment(
            @PathVariable Long candidateId,
            @Valid @RequestBody DepartmentTransferRequest request
    ) {
        return detailsService.transferDepartment(candidateId, request);
    }
}
