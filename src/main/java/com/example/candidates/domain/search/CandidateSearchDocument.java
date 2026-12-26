package com.example.candidates.domain.search;

import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.DateFormat;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;

import java.time.Instant;
import java.util.List;

/**
 * Denormalized Elasticsearch document for fast full-text, skill, department, and location search.
 *
 * <p>RBAC &amp; PII boundary: restricted HR/ADMIN-only fields ({@code addressLine}, {@code state},
 * {@code postalCode}, {@code currentSalary}, {@code expectedSalary}) and unnecessary PII
 * ({@code phone}, {@code notes}, {@code resumeUrl}) are intentionally EXCLUDED from this index
 * and remain strictly in MySQL.
 */
@Document(indexName = "#{@candidateSearchIndexName}")
public record CandidateSearchDocument(
        @Id
        Long id,

        @Field(type = FieldType.Text)
        String firstName,

        @Field(type = FieldType.Text)
        String lastName,

        @Field(type = FieldType.Text)
        String fullName,

        @Field(type = FieldType.Keyword)
        String email,

        @Field(type = FieldType.Text)
        String currentTitle,

        @Field(type = FieldType.Text)
        String currentCompany,

        @Field(type = FieldType.Double)
        Double yearsExperience,

        @Field(type = FieldType.Keyword)
        String status,

        @Field(type = FieldType.Keyword)
        String currentDepartmentCode,

        @Field(type = FieldType.Text)
        String currentDepartmentName,

        @Field(type = FieldType.Keyword)
        List<String> previousDepartmentCodes,

        @Field(type = FieldType.Keyword)
        List<String> skills,

        @Field(type = FieldType.Keyword)
        String city,

        @Field(type = FieldType.Keyword)
        String country,

        @Field(type = FieldType.Keyword)
        String workMode,

        @Field(type = FieldType.Boolean)
        boolean archived,

        @Field(type = FieldType.Date, format = DateFormat.date_time)
        Instant createdAt,

        @Field(type = FieldType.Date, format = DateFormat.date_time)
        Instant updatedAt
) {
}
