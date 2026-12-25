package com.example.candidates.repository.filter;

import com.example.candidates.exception.domain.InvalidRequestException;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Strict whitelist of columns allowed in dynamic filterBy and sort requests.
 * Sensitive fields (compensation, residential address) carry flags so callers without
 * HR/ADMIN roles receive 403 Forbidden instead of being able to infer values via filters.
 */
public enum CandidateFilterField {
    ID("id", "id", FieldType.LONG, false, false, false),
    FIRST_NAME("firstName", "first_name", FieldType.STRING, false, false, false),
    LAST_NAME("lastName", "last_name", FieldType.STRING, false, false, false),
    EMAIL("email", "email", FieldType.STRING, false, false, false),
    PHONE("phone", "phone", FieldType.STRING, true, false, false),
    CURRENT_TITLE("currentTitle", "current_title", FieldType.STRING, true, false, false),
    CURRENT_COMPANY("currentCompany", "current_company", FieldType.STRING, true, false, false),
    YEARS_EXPERIENCE("yearsExperience", "years_experience", FieldType.DECIMAL, false, false, false),
    STATUS("status", "status", FieldType.STATUS_ENUM, false, false, false),
    NOTES("notes", "notes", FieldType.STRING, true, false, false),
    ARCHIVED("archived", "is_archived", FieldType.BOOLEAN, false, false, false),
    CREATED_AT("createdAt", "created_at", FieldType.INSTANT, false, false, false),
    UPDATED_AT("updatedAt", "updated_at", FieldType.INSTANT, false, false, false),
    SKILLS("skills", "skills", FieldType.SKILLS, false, false, false),
    CURRENT_DEPARTMENT("currentDepartment", "department", FieldType.CURRENT_DEPARTMENT, true, false, false),
    PREVIOUS_DEPARTMENT("previousDepartment", "previous_department", FieldType.PREVIOUS_DEPARTMENT, false, false, false),
    CITY("city", "location", FieldType.WHEREABOUTS_STRING, true, false, false),
    COUNTRY("country", "country", FieldType.WHEREABOUTS_STRING, true, false, false),
    WORK_MODE("workMode", "work_mode", FieldType.WORK_MODE, false, false, false),
    EXPECTED_SALARY("expectedSalary", "expected_salary", FieldType.COMPENSATION_DECIMAL, true, true, false),
    CURRENT_SALARY("currentSalary", "current_salary", FieldType.COMPENSATION_DECIMAL, true, true, false),
    POSTAL_CODE("postalCode", "postal_code", FieldType.WHEREABOUTS_STRING, true, false, true),
    ADDRESS_LINE("addressLine", "address_line", FieldType.WHEREABOUTS_STRING, true, false, true);

    public enum FieldType {
        LONG,
        STRING,
        DECIMAL,
        STATUS_ENUM,
        BOOLEAN,
        INSTANT,
        SKILLS,
        CURRENT_DEPARTMENT,
        PREVIOUS_DEPARTMENT,
        WHEREABOUTS_STRING,
        WORK_MODE,
        COMPENSATION_DECIMAL
    }

    private static final Map<String, CandidateFilterField> LOOKUP = buildLookup();

    private final String attributeName;
    private final String alias;
    private final FieldType type;
    private final boolean nullable;
    private final boolean requiresCompensationRole;
    private final boolean requiresFullAddressRole;

    CandidateFilterField(
            String attributeName,
            String alias,
            FieldType type,
            boolean nullable,
            boolean requiresCompensationRole,
            boolean requiresFullAddressRole
    ) {
        this.attributeName = attributeName;
        this.alias = alias;
        this.type = type;
        this.nullable = nullable;
        this.requiresCompensationRole = requiresCompensationRole;
        this.requiresFullAddressRole = requiresFullAddressRole;
    }

    public String getAttributeName() {
        return attributeName;
    }

    public FieldType getType() {
        return type;
    }

    public boolean isNullable() {
        return nullable;
    }

    public boolean isRequiresCompensationRole() {
        return requiresCompensationRole;
    }

    public boolean isRequiresFullAddressRole() {
        return requiresFullAddressRole;
    }

    public static CandidateFilterField resolve(String rawColumnName) {
        if (rawColumnName == null || rawColumnName.isBlank()) {
            throw new InvalidRequestException("Filter columnName must not be blank.");
        }
        String key = rawColumnName.trim().toLowerCase(Locale.ROOT);
        CandidateFilterField match = LOOKUP.get(key);
        if (match == null) {
            String allowed = Arrays.stream(values())
                    .map(CandidateFilterField::getAttributeName)
                    .collect(Collectors.joining(", "));
            throw new InvalidRequestException(
                    "Unknown filter column '" + rawColumnName + "'. Allowed columns: " + allowed
            );
        }
        return match;
    }

    private static Map<String, CandidateFilterField> buildLookup() {
        Map<String, CandidateFilterField> map = Arrays.stream(values())
                .collect(Collectors.toMap(
                        f -> f.attributeName.toLowerCase(Locale.ROOT),
                        Function.identity()
                ));
        for (CandidateFilterField field : values()) {
            map.putIfAbsent(field.alias.toLowerCase(Locale.ROOT), field);
            map.putIfAbsent(field.name().toLowerCase(Locale.ROOT), field);
        }
        map.putIfAbsent("current_department", CURRENT_DEPARTMENT);
        return Map.copyOf(map);
    }
}
