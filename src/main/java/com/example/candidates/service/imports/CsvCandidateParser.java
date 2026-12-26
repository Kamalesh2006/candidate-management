package com.example.candidates.service.imports;

import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.exception.domain.InvalidRequestException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight RFC-4180 CSV parser supporting quoted fields, escaped quotes (""),
 * UTF-8 BOM stripping, CRLF/LF newlines, and flexible case-insensitive header ordering.
 * Skills inside a single CSV cell are split on {@code ;} or {@code |}.
 */
public final class CsvCandidateParser {

    private static final Set<String> REQUIRED_HEADERS = Set.of(
            "firstname", "lastname", "email", "yearsexperience"
    );

    private CsvCandidateParser() {
    }

    public static HeaderAndCount validateAndCountRows(String csvContent, int maxRows) {
        try (BufferedReader reader = new BufferedReader(new StringReader(csvContent))) {
            List<String> rawHeader = readNextRecord(reader);
            if (rawHeader == null || rawHeader.isEmpty()) {
                throw new InvalidRequestException("CSV file is empty or missing a header row.");
            }
            Map<String, Integer> headerIndex = indexHeader(rawHeader);

            int dataRows = 0;
            List<String> row;
            while ((row = readNextRecord(reader)) != null) {
                if (isBlankRow(row)) {
                    continue;
                }
                dataRows++;
                if (dataRows > maxRows) {
                    throw new InvalidRequestException(
                            "CSV file exceeds maximum allowed row count of " + maxRows + "."
                    );
                }
            }
            if (dataRows == 0) {
                throw new InvalidRequestException("CSV file contains no candidate data rows.");
            }
            return new HeaderAndCount(headerIndex, dataRows);
        } catch (IOException ex) {
            throw new InvalidRequestException("Unable to read CSV content.");
        }
    }

    public static List<ParsedCsvRow> parseAllRows(String csvContent) {
        try (BufferedReader reader = new BufferedReader(new StringReader(csvContent))) {
            List<String> rawHeader = readNextRecord(reader);
            if (rawHeader == null || rawHeader.isEmpty()) {
                throw new InvalidRequestException("CSV file is empty or missing a header row.");
            }
            Map<String, Integer> headerIndex = indexHeader(rawHeader);

            List<ParsedCsvRow> rows = new ArrayList<>();
            int rowNumber = 1; // 1-based data row index (excluding header)
            List<String> fields;
            while ((fields = readNextRecord(reader)) != null) {
                if (isBlankRow(fields)) {
                    continue;
                }
                rows.add(toParsedRow(rowNumber, fields, headerIndex));
                rowNumber++;
            }
            return rows;
        } catch (IOException ex) {
            throw new InvalidRequestException("Unable to parse CSV content.");
        }
    }

    private static Map<String, Integer> indexHeader(List<String> rawHeader) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < rawHeader.size(); i++) {
            String cell = rawHeader.get(i);
            if (i == 0 && !cell.isEmpty() && cell.charAt(0) == '\uFEFF') {
                cell = cell.substring(1);
            }
            String normalized = normalizeHeader(cell);
            if (!normalized.isEmpty()) {
                index.putIfAbsent(normalized, i);
            }
        }
        List<String> missing = REQUIRED_HEADERS.stream()
                .filter(h -> !index.containsKey(h))
                .sorted()
                .toList();
        if (!missing.isEmpty()) {
            throw new InvalidRequestException(
                    "CSV is missing required header column(s): " + String.join(", ", missing)
            );
        }
        return index;
    }

    private static String normalizeHeader(String raw) {
        return raw.trim()
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "")
                .toLowerCase(Locale.ROOT);
    }

    private static ParsedCsvRow toParsedRow(int rowNumber, List<String> fields, Map<String, Integer> header) {
        String firstName = get(fields, header, "firstname");
        String lastName = get(fields, header, "lastname");
        String email = get(fields, header, "email");
        String phone = emptyToNull(get(fields, header, "phone"));
        String currentTitle = emptyToNull(get(fields, header, "currenttitle"));
        String currentCompany = emptyToNull(get(fields, header, "currentcompany"));
        String rawYears = get(fields, header, "yearsexperience");
        String rawStatus = emptyToNull(get(fields, header, "status"));
        String departmentCode = emptyToNull(get(fields, header, "currentdepartmentcode"));
        if (departmentCode == null) {
            departmentCode = emptyToNull(get(fields, header, "departmentcode"));
        }
        String resumeUrl = emptyToNull(get(fields, header, "resumeurl"));
        String notes = emptyToNull(get(fields, header, "notes"));
        String rawSkills = emptyToNull(get(fields, header, "skills"));

        BigDecimal yearsExperience;
        try {
            yearsExperience = (rawYears == null || rawYears.isBlank()) ? BigDecimal.ZERO : new BigDecimal(rawYears.trim());
        } catch (NumberFormatException ex) {
            return new ParsedCsvRow(rowNumber, null, "yearsExperience must be a valid decimal number.");
        }

        CandidateStatus status = null;
        if (rawStatus != null) {
            try {
                status = CandidateStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return new ParsedCsvRow(rowNumber, null, "Invalid status value.");
            }
        }

        List<String> skills = parseSkills(rawSkills);
        CandidateRequest request = new CandidateRequest(
                firstName,
                lastName,
                email,
                phone,
                currentTitle,
                currentCompany,
                yearsExperience,
                status,
                departmentCode,
                resumeUrl,
                notes,
                skills,
                null
        );
        return new ParsedCsvRow(rowNumber, request, null);
    }

    private static List<String> parseSkills(String rawSkills) {
        if (rawSkills == null || rawSkills.isBlank()) {
            return List.of();
        }
        String[] parts = rawSkills.split("[;|]");
        List<String> skills = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                skills.add(trimmed);
            }
        }
        return skills;
    }

    private static String get(List<String> fields, Map<String, Integer> header, String key) {
        Integer idx = header.get(key);
        if (idx == null || idx >= fields.size()) {
            return null;
        }
        return fields.get(idx);
    }

    private static String emptyToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isBlankRow(List<String> row) {
        for (String cell : row) {
            if (cell != null && !cell.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static List<String> readNextRecord(BufferedReader reader) throws IOException {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean started = false;

        int ch;
        while ((ch = reader.read()) != -1) {
            started = true;
            if (inQuotes) {
                if (ch == '"') {
                    reader.mark(1);
                    int next = reader.read();
                    if (next == '"') {
                        current.append('"');
                    } else {
                        inQuotes = false;
                        if (next != -1) {
                            reader.reset();
                        }
                    }
                } else {
                    current.append((char) ch);
                }
            } else {
                if (ch == '"') {
                    inQuotes = true;
                } else if (ch == ',') {
                    fields.add(current.toString());
                    current.setLength(0);
                } else if (ch == '\r') {
                    reader.mark(1);
                    int next = reader.read();
                    if (next != '\n' && next != -1) {
                        reader.reset();
                    }
                    fields.add(current.toString());
                    return fields;
                } else if (ch == '\n') {
                    fields.add(current.toString());
                    return fields;
                } else {
                    current.append((char) ch);
                }
            }
        }

        if (inQuotes) {
            throw new InvalidRequestException("CSV contains an unclosed quoted field.");
        }
        if (!started) {
            return null;
        }
        fields.add(current.toString());
        return fields;
    }

    public record HeaderAndCount(Map<String, Integer> headerIndex, int dataRowCount) {
    }

    public record ParsedCsvRow(int rowNumber, CandidateRequest request, String parseError) {
    }
}
