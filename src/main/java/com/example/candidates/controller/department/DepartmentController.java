package com.example.candidates.controller.department;

import com.example.candidates.dto.department.DepartmentRequest;
import com.example.candidates.dto.department.DepartmentResponse;
import com.example.candidates.service.candidate.CandidateDetailsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/departments")
@Tag(name = "Departments", description = "Department catalog used for current and historical candidate assignments")
public class DepartmentController {

    private final CandidateDetailsService detailsService;

    public DepartmentController(CandidateDetailsService detailsService) {
        this.detailsService = detailsService;
    }

    @GetMapping
    @Operation(summary = "List all departments")
    public List<DepartmentResponse> listDepartments() {
        return detailsService.listDepartments();
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Create a department (HR / ADMIN only)")
    public ResponseEntity<DepartmentResponse> createDepartment(@Valid @RequestBody DepartmentRequest request) {
        DepartmentResponse created = detailsService.createDepartment(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();
        return ResponseEntity.created(location).body(created);
    }
}
