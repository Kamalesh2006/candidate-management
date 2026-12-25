package com.example.candidates.dto.department;

import com.example.candidates.domain.department.Department;

public record DepartmentResponse(
        Long id,
        String code,
        String name,
        String description
) {
    public static DepartmentResponse from(Department department) {
        if (department == null) {
            return null;
        }
        return new DepartmentResponse(
                department.getId(),
                department.getCode(),
                department.getName(),
                department.getDescription()
        );
    }
}
