package com.example.candidates.dto.filter;

import com.example.candidates.exception.domain.InvalidRequestException;
import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.Locale;

/**
 * Supported filter operations for dynamic candidate list filtering.
 * Accepts both readable names (eq, neq, contains, in, gt, gte, lt, lte) and symbols (=, !=, >, >=, <, <=).
 */
public enum FilterOperator {
    EQ,
    NEQ,
    CONTAINS,
    IN,
    GT,
    GTE,
    LT,
    LTE;

    @JsonCreator
    public static FilterOperator parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidRequestException("Filter operation must not be blank.");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "=", "EQ" -> EQ;
            case "!=", "<>", "NEQ" -> NEQ;
            case "CONTAINS", "LIKE" -> CONTAINS;
            case "IN" -> IN;
            case ">", "GT" -> GT;
            case ">=", "GTE" -> GTE;
            case "<", "LT" -> LT;
            case "<=", "LTE" -> LTE;
            default -> throw new InvalidRequestException(
                    "Unsupported filter operation '" + raw
                            + "'. Allowed values: = (eq), != (neq), contains, in, > (gt), >= (gte), < (lt), <= (lte)."
            );
        };
    }
}
