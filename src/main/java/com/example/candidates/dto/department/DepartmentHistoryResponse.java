package com.example.candidates.dto.department;

import com.example.candidates.domain.department.CandidateDepartmentHistory;

import java.time.LocalDate;

public record DepartmentHistoryResponse(
        Long id,
        String departmentCode,
        String departmentName,
        String roleTitle,
        LocalDate startDate,
        LocalDate endDate,
        boolean current,
        String notes
) {
    public static DepartmentHistoryResponse from(CandidateDepartmentHistory history) {
        return new DepartmentHistoryResponse(
                history.getId(),
                history.getDepartment().getCode(),
                history.getDepartment().getName(),
                history.getRoleTitle(),
                history.getStartDate(),
                history.getEndDate(),
                history.getEndDate() == null,
                history.getNotes()
        );
    }
}
