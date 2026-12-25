package com.example.candidates.repository.filter;

import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidateCompensation;
import com.example.candidates.domain.department.CandidateDepartmentHistory;
import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.domain.candidate.CandidateWhereabouts;
import com.example.candidates.domain.department.Department;
import com.example.candidates.domain.skill.Skill;
import com.example.candidates.domain.candidate.WorkMode;
import com.example.candidates.dto.filter.CandidateSearchCriteria;
import com.example.candidates.dto.filter.FilterCondition;
import com.example.candidates.dto.filter.FilterOperator;
import com.example.candidates.dto.filter.SkillMatchMode;
import com.example.candidates.exception.domain.InvalidRequestException;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Dynamic, type-safe JPA Specifications spanning segregated tables (whereabouts,
 * compensation, departments, department history, and skills) via correlated EXISTS
 * subqueries, plus composable keyset (cursor) pagination predicates.
 */
public final class CandidateSpecifications {

    public static final int MAX_IN_VALUES = 50;
    private static final char LIKE_ESCAPE_CHAR = '\\';

    private CandidateSpecifications() {
    }

    public static Specification<Candidate> matching(CandidateSearchCriteria criteria) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            List<FilterCondition> dynamicFilters =
                    criteria.dynamicFilters() != null ? criteria.dynamicFilters() : List.of();

            boolean hasExplicitArchivedFilter = dynamicFilters.stream()
                    .anyMatch(f -> f != null && CandidateFilterField.resolve(f.columnName()) == CandidateFilterField.ARCHIVED);

            if (!criteria.includeArchived() && !hasExplicitArchivedFilter) {
                predicates.add(cb.isFalse(root.get("archived")));
            }

            if (hasText(criteria.query())) {
                String pattern = containsPattern(criteria.query());
                predicates.add(buildKeywordPredicate(root, query, cb, pattern));
            }

            if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
                predicates.add(root.get("status").in(criteria.statuses()));
            }

            if (hasText(criteria.location())) {
                predicates.add(whereaboutsStringSubquery(
                        root, query, cb, "city", FilterOperator.CONTAINS, criteria.location()
                ));
            }

            if (criteria.minExperience() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("yearsExperience"), criteria.minExperience()));
            }
            if (criteria.maxExperience() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("yearsExperience"), criteria.maxExperience()));
            }

            if (criteria.minSalary() != null) {
                predicates.add(compensationRangeSubquery(
                        root, query, cb, "expectedSalary", FilterOperator.GTE, criteria.minSalary()
                ));
            }
            if (criteria.maxSalary() != null) {
                predicates.add(compensationRangeSubquery(
                        root, query, cb, "expectedSalary", FilterOperator.LTE, criteria.maxSalary()
                ));
            }

            Set<String> normalizedSkills = normalizeSkills(criteria.skills());
            if (!normalizedSkills.isEmpty()) {
                SkillMatchMode mode = criteria.skillMatchMode() != null ? criteria.skillMatchMode() : SkillMatchMode.ALL;
                if (mode == SkillMatchMode.ALL) {
                    for (String skill : normalizedSkills) {
                        predicates.add(hasSkill(root, query, cb, skill));
                    }
                } else {
                    predicates.add(hasAnySkill(root, query, cb, normalizedSkills));
                }
            }

            for (FilterCondition condition : dynamicFilters) {
                predicates.add(buildDynamicPredicate(root, query, cb, condition));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Keyset predicate seeking strictly past (sortValue, id) in the requested sort direction.
     * Pairs with a matching primary + id ORDER BY so cursor pagination works alongside any
     * combination of search and filterBy predicates without O(N) OFFSET scans.
     */
    public static Specification<Candidate> afterCursor(
            String sortField,
            Sort.Direction direction,
            String rawSortValue,
            Long cursorId
    ) {
        return (root, query, cb) -> {
            Predicate tieBreak = direction == Sort.Direction.DESC
                    ? cb.lessThan(root.get("id"), cursorId)
                    : cb.greaterThan(root.get("id"), cursorId);

            if ("id".equals(sortField)) {
                return tieBreak;
            }
            return switch (sortField) {
                case "updatedAt", "createdAt" -> buildKeysetPredicate(
                        root.<Instant>get(sortField),
                        parseInstant(rawSortValue, CandidateFilterField.resolve(sortField)),
                        direction, tieBreak, cb
                );
                case "yearsExperience" -> buildKeysetPredicate(
                        root.<BigDecimal>get(sortField),
                        parseDecimal(rawSortValue, CandidateFilterField.resolve(sortField)),
                        direction, tieBreak, cb
                );
                case "status" -> buildKeysetPredicate(
                        root.<CandidateStatus>get(sortField),
                        parseStatus(rawSortValue),
                        direction, tieBreak, cb
                );
                case "firstName", "lastName", "email" -> buildKeysetPredicate(
                        root.<String>get(sortField),
                        rawSortValue,
                        direction, tieBreak, cb
                );
                default -> throw new InvalidRequestException(
                        "Cursor pagination is not supported for sort field '" + sortField + "'."
                );
            };
        };
    }

    private static <T extends Comparable<? super T>> Predicate buildKeysetPredicate(
            Path<T> path,
            T cursorValue,
            Sort.Direction direction,
            Predicate idTieBreak,
            CriteriaBuilder cb
    ) {
        Predicate primaryCompare = direction == Sort.Direction.DESC
                ? cb.lessThan(path, cursorValue)
                : cb.greaterThan(path, cursorValue);
        return cb.or(primaryCompare, cb.and(cb.equal(path, cursorValue), idTieBreak));
    }

    private static Predicate buildDynamicPredicate(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            FilterCondition condition
    ) {
        if (condition == null) {
            throw new InvalidRequestException("Filter condition must not be null.");
        }
        CandidateFilterField field = CandidateFilterField.resolve(condition.columnName());
        FilterOperator op = condition.operation();
        if (op == null) {
            throw new InvalidRequestException("Filter operation is required for column '" + field.getAttributeName() + "'.");
        }
        if (condition.value() == null) {
            throw new InvalidRequestException("Filter value is required for column '" + field.getAttributeName() + "'.");
        }

        return switch (field.getType()) {
            case STRING -> buildStringPredicate(root.get(field.getAttributeName()), field, op, condition.value(), cb);
            case STATUS_ENUM -> buildEnumPredicate(root.get(field.getAttributeName()), field, op, condition.value(), cb);
            case LONG -> buildComparablePredicate(
                    root.<Long>get(field.getAttributeName()), field, op, condition.value(), cb,
                    raw -> parseLong(raw, field)
            );
            case DECIMAL -> buildComparablePredicate(
                    root.<BigDecimal>get(field.getAttributeName()), field, op, condition.value(), cb,
                    raw -> parseDecimal(raw, field)
            );
            case INSTANT -> buildComparablePredicate(
                    root.<Instant>get(field.getAttributeName()), field, op, condition.value(), cb,
                    raw -> parseInstant(raw, field)
            );
            case BOOLEAN -> buildBooleanPredicate(root.get(field.getAttributeName()), field, op, condition.value(), cb);
            case SKILLS -> buildSkillFilterPredicate(root, query, cb, op, condition.value());
            case CURRENT_DEPARTMENT -> buildCurrentDepartmentPredicate(root, cb, op, condition.value());
            case PREVIOUS_DEPARTMENT -> buildPreviousDepartmentPredicate(root, query, cb, op, condition.value());
            case WHEREABOUTS_STRING -> whereaboutsStringSubquery(
                    root, query, cb, field.getAttributeName(), op, condition.value()
            );
            case WORK_MODE -> whereaboutsWorkModeSubquery(root, query, cb, op, condition.value());
            case COMPENSATION_DECIMAL -> compensationFilterSubquery(root, query, cb, field, op, condition.value());
        };
    }

    private static Predicate buildCurrentDepartmentPredicate(
            Root<Candidate> root,
            CriteriaBuilder cb,
            FilterOperator op,
            Object rawValue
    ) {
        Join<Candidate, Department> deptJoin = root.join("currentDepartment", JoinType.LEFT);
        Expression<String> codeExpr = cb.lower(cb.coalesce(deptJoin.get("code"), ""));
        Expression<String> nameExpr = cb.lower(cb.coalesce(deptJoin.get("name"), ""));

        return switch (op) {
            case EQ -> {
                String target = requireSingleText(rawValue, CandidateFilterField.CURRENT_DEPARTMENT).toLowerCase(Locale.ROOT);
                yield cb.or(cb.equal(codeExpr, target), cb.equal(nameExpr, target));
            }
            case NEQ -> {
                String target = requireSingleText(rawValue, CandidateFilterField.CURRENT_DEPARTMENT).toLowerCase(Locale.ROOT);
                yield cb.or(
                        cb.isNull(root.get("currentDepartment")),
                        cb.and(cb.notEqual(codeExpr, target), cb.notEqual(nameExpr, target))
                );
            }
            case CONTAINS -> {
                String pattern = containsPattern(requireSingleText(rawValue, CandidateFilterField.CURRENT_DEPARTMENT));
                yield cb.or(
                        cb.like(codeExpr, pattern, LIKE_ESCAPE_CHAR),
                        cb.like(nameExpr, pattern, LIKE_ESCAPE_CHAR)
                );
            }
            case IN -> {
                List<String> values = extractStringList(rawValue, CandidateFilterField.CURRENT_DEPARTMENT).stream()
                        .map(v -> v.toLowerCase(Locale.ROOT))
                        .toList();
                yield cb.or(codeExpr.in(values), nameExpr.in(values));
            }
            default -> throw unsupportedOperator(op, CandidateFilterField.CURRENT_DEPARTMENT);
        };
    }

    private static Predicate buildPreviousDepartmentPredicate(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            FilterOperator op,
            Object rawValue
    ) {
        return switch (op) {
            case EQ, CONTAINS, IN -> cb.exists(previousDeptSubquery(root, query, cb, op, rawValue));
            case NEQ -> cb.not(cb.exists(previousDeptSubquery(root, query, cb, FilterOperator.EQ, rawValue)));
            default -> throw unsupportedOperator(op, CandidateFilterField.PREVIOUS_DEPARTMENT);
        };
    }

    private static Subquery<Long> previousDeptSubquery(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            FilterOperator op,
            Object rawValue
    ) {
        Subquery<Long> subquery = query.subquery(Long.class);
        Root<CandidateDepartmentHistory> hist = subquery.from(CandidateDepartmentHistory.class);
        Join<CandidateDepartmentHistory, Department> dept = hist.join("department");
        Expression<String> codeExpr = cb.lower(dept.get("code"));
        Expression<String> nameExpr = cb.lower(dept.get("name"));

        Predicate match = switch (op) {
            case EQ -> {
                String target = requireSingleText(rawValue, CandidateFilterField.PREVIOUS_DEPARTMENT).toLowerCase(Locale.ROOT);
                yield cb.or(cb.equal(codeExpr, target), cb.equal(nameExpr, target));
            }
            case CONTAINS -> {
                String pattern = containsPattern(requireSingleText(rawValue, CandidateFilterField.PREVIOUS_DEPARTMENT));
                yield cb.or(
                        cb.like(codeExpr, pattern, LIKE_ESCAPE_CHAR),
                        cb.like(nameExpr, pattern, LIKE_ESCAPE_CHAR)
                );
            }
            case IN -> {
                List<String> values = extractStringList(rawValue, CandidateFilterField.PREVIOUS_DEPARTMENT).stream()
                        .map(v -> v.toLowerCase(Locale.ROOT))
                        .toList();
                yield cb.or(codeExpr.in(values), nameExpr.in(values));
            }
            default -> throw unsupportedOperator(op, CandidateFilterField.PREVIOUS_DEPARTMENT);
        };

        subquery.select(hist.get("id"))
                .where(
                        cb.equal(hist.get("candidate").get("id"), root.get("id")),
                        cb.isNotNull(hist.get("endDate")),
                        match
                );
        return subquery;
    }

    private static Predicate whereaboutsStringSubquery(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            String attributeName,
            FilterOperator op,
            Object rawValue
    ) {
        CandidateFilterField field = CandidateFilterField.resolve(attributeName);
        if (op == FilterOperator.NEQ) {
            Subquery<Long> eqSub = query.subquery(Long.class);
            Root<CandidateWhereabouts> wb = eqSub.from(CandidateWhereabouts.class);
            String target = requireSingleText(rawValue, field).toLowerCase(Locale.ROOT);
            eqSub.select(wb.get("candidateId"))
                    .where(
                            cb.equal(wb.get("candidateId"), root.get("id")),
                            cb.equal(cb.lower(cb.coalesce(wb.get(attributeName), "")), target)
                    );
            return cb.not(cb.exists(eqSub));
        }

        Subquery<Long> sub = query.subquery(Long.class);
        Root<CandidateWhereabouts> wb = sub.from(CandidateWhereabouts.class);
        Expression<String> lowered = cb.lower(cb.coalesce(wb.get(attributeName), ""));
        Predicate match = switch (op) {
            case EQ -> cb.equal(lowered, requireSingleText(rawValue, field).toLowerCase(Locale.ROOT));
            case CONTAINS -> cb.like(lowered, containsPattern(requireSingleText(rawValue, field)), LIKE_ESCAPE_CHAR);
            case IN -> {
                List<String> values = extractStringList(rawValue, field).stream()
                        .map(v -> v.toLowerCase(Locale.ROOT))
                        .toList();
                yield lowered.in(values);
            }
            default -> throw unsupportedOperator(op, field);
        };
        sub.select(wb.get("candidateId"))
                .where(cb.equal(wb.get("candidateId"), root.get("id")), match);
        return cb.exists(sub);
    }

    private static Predicate whereaboutsWorkModeSubquery(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            FilterOperator op,
            Object rawValue
    ) {
        if (op == FilterOperator.NEQ) {
            Subquery<Long> sub = query.subquery(Long.class);
            Root<CandidateWhereabouts> wb = sub.from(CandidateWhereabouts.class);
            WorkMode target = parseWorkMode(requireSingleText(rawValue, CandidateFilterField.WORK_MODE));
            sub.select(wb.get("candidateId"))
                    .where(
                            cb.equal(wb.get("candidateId"), root.get("id")),
                            cb.equal(wb.get("workMode"), target)
                    );
            return cb.not(cb.exists(sub));
        }
        Subquery<Long> sub = query.subquery(Long.class);
        Root<CandidateWhereabouts> wb = sub.from(CandidateWhereabouts.class);
        Predicate match = switch (op) {
            case EQ -> cb.equal(wb.get("workMode"), parseWorkMode(requireSingleText(rawValue, CandidateFilterField.WORK_MODE)));
            case IN -> wb.get("workMode").in(
                    extractStringList(rawValue, CandidateFilterField.WORK_MODE).stream()
                            .map(CandidateSpecifications::parseWorkMode)
                            .toList()
            );
            default -> throw unsupportedOperator(op, CandidateFilterField.WORK_MODE);
        };
        sub.select(wb.get("candidateId"))
                .where(cb.equal(wb.get("candidateId"), root.get("id")), match);
        return cb.exists(sub);
    }

    private static Predicate compensationFilterSubquery(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            CandidateFilterField field,
            FilterOperator op,
            Object rawValue
    ) {
        String attr = field.getAttributeName();
        if (op == FilterOperator.NEQ) {
            BigDecimal val = parseDecimal(requireSingleText(rawValue, field), field);
            Subquery<Long> sub = query.subquery(Long.class);
            Root<CandidateCompensation> comp = sub.from(CandidateCompensation.class);
            sub.select(comp.get("candidateId"))
                    .where(
                            cb.equal(comp.get("candidateId"), root.get("id")),
                            cb.equal(comp.get(attr), val)
                    );
            return cb.not(cb.exists(sub));
        }
        Subquery<Long> sub = query.subquery(Long.class);
        Root<CandidateCompensation> comp = sub.from(CandidateCompensation.class);
        Path<BigDecimal> path = comp.get(attr);
        Predicate match = switch (op) {
            case EQ -> cb.equal(path, parseDecimal(requireSingleText(rawValue, field), field));
            case GT -> cb.greaterThan(path, parseDecimal(requireSingleText(rawValue, field), field));
            case GTE -> cb.greaterThanOrEqualTo(path, parseDecimal(requireSingleText(rawValue, field), field));
            case LT -> cb.lessThan(path, parseDecimal(requireSingleText(rawValue, field), field));
            case LTE -> cb.lessThanOrEqualTo(path, parseDecimal(requireSingleText(rawValue, field), field));
            case IN -> path.in(extractStringList(rawValue, field).stream().map(v -> parseDecimal(v, field)).toList());
            default -> throw unsupportedOperator(op, field);
        };
        sub.select(comp.get("candidateId"))
                .where(cb.equal(comp.get("candidateId"), root.get("id")), match);
        return cb.exists(sub);
    }

    private static Predicate compensationRangeSubquery(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            String attributeName,
            FilterOperator op,
            BigDecimal value
    ) {
        Subquery<Long> sub = query.subquery(Long.class);
        Root<CandidateCompensation> comp = sub.from(CandidateCompensation.class);
        Path<BigDecimal> path = comp.get(attributeName);
        Predicate cmp = op == FilterOperator.GTE
                ? cb.greaterThanOrEqualTo(path, value)
                : cb.lessThanOrEqualTo(path, value);
        sub.select(comp.get("candidateId"))
                .where(cb.equal(comp.get("candidateId"), root.get("id")), cmp);
        return cb.exists(sub);
    }

    private static Predicate buildStringPredicate(
            Path<String> path,
            CandidateFilterField field,
            FilterOperator op,
            Object rawValue,
            CriteriaBuilder cb
    ) {
        Expression<String> lowered = cb.lower(cb.coalesce(path, ""));
        return switch (op) {
            case EQ -> cb.equal(lowered, requireSingleText(rawValue, field).toLowerCase(Locale.ROOT));
            case NEQ -> {
                String target = requireSingleText(rawValue, field).toLowerCase(Locale.ROOT);
                Predicate notEqual = cb.notEqual(lowered, target);
                yield field.isNullable() ? cb.or(cb.isNull(path), notEqual) : notEqual;
            }
            case CONTAINS -> cb.like(lowered, containsPattern(requireSingleText(rawValue, field)), LIKE_ESCAPE_CHAR);
            case IN -> lowered.in(extractStringList(rawValue, field).stream()
                    .map(v -> v.toLowerCase(Locale.ROOT)).toList());
            default -> throw unsupportedOperator(op, field);
        };
    }

    private static Predicate buildEnumPredicate(
            Path<CandidateStatus> path,
            CandidateFilterField field,
            FilterOperator op,
            Object rawValue,
            CriteriaBuilder cb
    ) {
        return switch (op) {
            case EQ -> cb.equal(path, parseStatus(requireSingleText(rawValue, field)));
            case NEQ -> cb.notEqual(path, parseStatus(requireSingleText(rawValue, field)));
            case IN -> path.in(extractStringList(rawValue, field).stream()
                    .map(CandidateSpecifications::parseStatus).toList());
            default -> throw unsupportedOperator(op, field);
        };
    }

    private static Predicate buildBooleanPredicate(
            Path<Boolean> path,
            CandidateFilterField field,
            FilterOperator op,
            Object rawValue,
            CriteriaBuilder cb
    ) {
        return switch (op) {
            case EQ -> cb.equal(path, parseBoolean(requireSingleText(rawValue, field), field));
            case NEQ -> cb.notEqual(path, parseBoolean(requireSingleText(rawValue, field), field));
            case IN -> path.in(extractStringList(rawValue, field).stream()
                    .map(v -> parseBoolean(v, field)).toList());
            default -> throw unsupportedOperator(op, field);
        };
    }

    private static <T extends Comparable<? super T>> Predicate buildComparablePredicate(
            Path<T> path,
            CandidateFilterField field,
            FilterOperator op,
            Object rawValue,
            CriteriaBuilder cb,
            Function<String, T> parser
    ) {
        return switch (op) {
            case EQ -> cb.equal(path, parser.apply(requireSingleText(rawValue, field)));
            case NEQ -> {
                Predicate notEqual = cb.notEqual(path, parser.apply(requireSingleText(rawValue, field)));
                yield field.isNullable() ? cb.or(cb.isNull(path), notEqual) : notEqual;
            }
            case GT -> cb.greaterThan(path, parser.apply(requireSingleText(rawValue, field)));
            case GTE -> cb.greaterThanOrEqualTo(path, parser.apply(requireSingleText(rawValue, field)));
            case LT -> cb.lessThan(path, parser.apply(requireSingleText(rawValue, field)));
            case LTE -> cb.lessThanOrEqualTo(path, parser.apply(requireSingleText(rawValue, field)));
            case IN -> path.in(extractStringList(rawValue, field).stream().map(parser).toList());
            default -> throw unsupportedOperator(op, field);
        };
    }

    private static Predicate buildSkillFilterPredicate(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            FilterOperator op,
            Object rawValue
    ) {
        return switch (op) {
            case EQ -> hasSkill(root, query, cb, Skill.normalize(requireSingleText(rawValue, CandidateFilterField.SKILLS)));
            case NEQ -> cb.not(hasSkill(root, query, cb, Skill.normalize(requireSingleText(rawValue, CandidateFilterField.SKILLS))));
            case CONTAINS -> buildSkillLikeSubquery(root, query, cb, containsPattern(requireSingleText(rawValue, CandidateFilterField.SKILLS)));
            case IN -> hasAnySkill(root, query, cb, normalizeSkills(extractStringList(rawValue, CandidateFilterField.SKILLS)));
            default -> throw unsupportedOperator(op, CandidateFilterField.SKILLS);
        };
    }

    private static Predicate buildKeywordPredicate(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            String pattern
    ) {
        Predicate skillMatch = buildSkillLikeSubquery(root, query, cb, pattern);

        Subquery<Long> citySub = query.subquery(Long.class);
        Root<CandidateWhereabouts> wb = citySub.from(CandidateWhereabouts.class);
        citySub.select(wb.get("candidateId"))
                .where(
                        cb.equal(wb.get("candidateId"), root.get("id")),
                        cb.like(cb.lower(cb.coalesce(wb.get("city"), "")), pattern, LIKE_ESCAPE_CHAR)
                );

        Join<Candidate, Department> deptJoin = root.join("currentDepartment", JoinType.LEFT);

        return cb.or(
                cb.like(cb.lower(root.get("firstName")), pattern, LIKE_ESCAPE_CHAR),
                cb.like(cb.lower(root.get("lastName")), pattern, LIKE_ESCAPE_CHAR),
                cb.like(cb.lower(root.get("email")), pattern, LIKE_ESCAPE_CHAR),
                cb.like(cb.lower(cb.coalesce(root.get("currentTitle"), "")), pattern, LIKE_ESCAPE_CHAR),
                cb.like(cb.lower(cb.coalesce(root.get("currentCompany"), "")), pattern, LIKE_ESCAPE_CHAR),
                cb.like(cb.lower(cb.coalesce(deptJoin.get("name"), "")), pattern, LIKE_ESCAPE_CHAR),
                cb.like(cb.lower(cb.coalesce(deptJoin.get("code"), "")), pattern, LIKE_ESCAPE_CHAR),
                cb.exists(citySub),
                skillMatch
        );
    }

    private static Predicate buildSkillLikeSubquery(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            String pattern
    ) {
        Subquery<Long> subquery = query.subquery(Long.class);
        Root<Candidate> subRoot = subquery.from(Candidate.class);
        Join<Candidate, Skill> skillJoin = subRoot.join("skills");
        subquery.select(subRoot.get("id"))
                .where(
                        cb.equal(subRoot.get("id"), root.get("id")),
                        cb.like(skillJoin.get("normalizedName"), pattern, LIKE_ESCAPE_CHAR)
                );
        return cb.exists(subquery);
    }

    private static Predicate hasSkill(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            String normalizedSkill
    ) {
        Subquery<Long> subquery = query.subquery(Long.class);
        Root<Candidate> subRoot = subquery.from(Candidate.class);
        Join<Candidate, Skill> skillJoin = subRoot.join("skills");
        subquery.select(subRoot.get("id"))
                .where(
                        cb.equal(subRoot.get("id"), root.get("id")),
                        cb.equal(skillJoin.get("normalizedName"), normalizedSkill)
                );
        return cb.exists(subquery);
    }

    private static Predicate hasAnySkill(
            Root<Candidate> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            Set<String> normalizedSkills
    ) {
        Subquery<Long> subquery = query.subquery(Long.class);
        Root<Candidate> subRoot = subquery.from(Candidate.class);
        Join<Candidate, Skill> skillJoin = subRoot.join("skills");
        subquery.select(subRoot.get("id"))
                .where(
                        cb.equal(subRoot.get("id"), root.get("id")),
                        skillJoin.get("normalizedName").in(normalizedSkills)
                );
        return cb.exists(subquery);
    }

    private static String requireSingleText(Object rawValue, CandidateFilterField field) {
        if (rawValue instanceof Collection<?>) {
            throw new InvalidRequestException(
                    "Column '" + field.getAttributeName() + "' expects a single scalar value for this operation."
            );
        }
        String text = rawValue.toString().trim();
        if (text.isEmpty()) {
            throw new InvalidRequestException("Filter value for column '" + field.getAttributeName() + "' must not be blank.");
        }
        return text;
    }

    private static List<String> extractStringList(Object rawValue, CandidateFilterField field) {
        List<String> values = new ArrayList<>();
        if (rawValue instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item != null && !item.toString().isBlank()) {
                    values.add(item.toString().trim());
                }
            }
        } else {
            for (String part : rawValue.toString().split(",")) {
                if (!part.isBlank()) {
                    values.add(part.trim());
                }
            }
        }
        if (values.isEmpty()) {
            throw new InvalidRequestException(
                    "IN filter for column '" + field.getAttributeName() + "' requires at least one non-blank value."
            );
        }
        if (values.size() > MAX_IN_VALUES) {
            throw new InvalidRequestException(
                    "IN filter for column '" + field.getAttributeName() + "' supports at most " + MAX_IN_VALUES + " values."
            );
        }
        return values;
    }

    private static CandidateStatus parseStatus(String raw) {
        try {
            return CandidateStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestException(
                    "Invalid status value '" + raw + "'. Allowed values: NEW, SCREENING, INTERVIEW, OFFERED, HIRED, REJECTED, ON_HOLD."
            );
        }
    }

    private static WorkMode parseWorkMode(String raw) {
        try {
            return WorkMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestException(
                    "Invalid workMode value '" + raw + "'. Allowed values: ONSITE, HYBRID, REMOTE."
            );
        }
    }

    private static Long parseLong(String raw, CandidateFilterField field) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            throw new InvalidRequestException("Invalid integer value '" + raw + "' for column '" + field.getAttributeName() + "'.");
        }
    }

    private static BigDecimal parseDecimal(String raw, CandidateFilterField field) {
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException ex) {
            throw new InvalidRequestException("Invalid numeric value '" + raw + "' for column '" + field.getAttributeName() + "'.");
        }
    }

    private static Instant parseInstant(String raw, CandidateFilterField field) {
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException ex) {
            throw new InvalidRequestException(
                    "Invalid ISO-8601 timestamp '" + raw + "' for column '" + field.getAttributeName()
                            + "'. Example: 2026-12-01T00:00:00Z"
            );
        }
    }

    private static Boolean parseBoolean(String raw, CandidateFilterField field) {
        if ("true".equalsIgnoreCase(raw)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return Boolean.FALSE;
        }
        throw new InvalidRequestException(
                "Invalid boolean value '" + raw + "' for column '" + field.getAttributeName() + "'. Allowed values: true, false."
        );
    }

    private static InvalidRequestException unsupportedOperator(FilterOperator op, CandidateFilterField field) {
        return new InvalidRequestException(
                "Operation '" + op + "' is not supported for column '" + field.getAttributeName()
                        + "' (type: " + field.getType() + ")."
        );
    }

    private static Set<String> normalizeSkills(List<String> skills) {
        if (skills == null || skills.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String skill : skills) {
            if (hasText(skill)) {
                normalized.add(Skill.normalize(skill));
            }
        }
        return normalized;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    static String containsPattern(String rawInput) {
        String escaped = rawInput.trim()
                .toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
