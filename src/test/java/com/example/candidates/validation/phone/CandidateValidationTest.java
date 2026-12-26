package com.example.candidates.validation.phone;

import com.example.candidates.domain.candidate.CandidateStatus;
import com.example.candidates.dto.candidate.CandidateRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @ParameterizedTest
    @ValueSource(strings = {"Ananya", "O'Connor", "Jean-Luc", "José", "R. Kumar", "  Asha  "})
    void validInternationalNamesPass(String name) {
        Set<ConstraintViolation<CandidateRequest>> violations = validator.validate(requestWith(name, "Rao", "+91-9845012345"));
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "12345", "John@!#", "---", ".Start"})
    void invalidNamesAreRejected(String badName) {
        Set<ConstraintViolation<CandidateRequest>> violations = validator.validate(requestWith(badName, "Rao", "+91-9845012345"));
        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).contains("firstName");
    }

    @Test
    void overMaxLengthNameIsRejected() {
        String tooLong = "A".repeat(101);
        Set<ConstraintViolation<CandidateRequest>> violations = validator.validate(requestWith(tooLong, "Rao", null));
        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).contains("firstName");
    }

    @Test
    void oversizedEmailAndNegativeVersionAndBadDeptCodeAreRejected() {
        String email500 = "a".repeat(488) + "@example.com";
        CandidateRequest bad = new CandidateRequest(
                "Ananya", "Rao", email500, "+91-9845012345", "Engineer", "Acme",
                new BigDecimal("4.0"), CandidateStatus.NEW, "X", "https://example.com/cv.pdf",
                "Notes", List.of("Java"), -1L
        );
        Set<ConstraintViolation<CandidateRequest>> violations = validator.validate(bad);
        assertThat(violations)
                .extracting(v -> v.getPropertyPath().toString())
                .contains("email", "currentDepartmentCode", "expectedVersion");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "+91-9845012345", "(415) 555-0199", "+44 20 7946 0958", "9845012345", "1234567"})
    void validPhonesPass(String phone) {
        Set<ConstraintViolation<CandidateRequest>> violations = validator.validate(requestWith("Ananya", "Rao", phone));
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"   ", "---", "()", "123", "12345678901234567890", "91+98450+12345", "(9845012345", "abc-1234567"})
    void invalidPhonesAreRejected(String badPhone) {
        Set<ConstraintViolation<CandidateRequest>> violations = validator.validate(requestWith("Ananya", "Rao", badPhone));
        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).contains("phone");
    }

    @Test
    void nullYearsExperienceIsAllowedAndNegativeIsRejected() {
        CandidateRequest omittedExp = new CandidateRequest(
                "Ananya", "Rao", "valid.user@example.com", "+91-9845012345", "Engineer", "Acme",
                null, CandidateStatus.NEW, "ENG", "https://example.com/cv.pdf",
                "Clean notes", List.of("Java"), null
        );
        assertThat(validator.validate(omittedExp)).isEmpty();

        CandidateRequest negativeExp = new CandidateRequest(
                "Ananya", "Rao", "valid.user@example.com", "+91-9845012345", "Engineer", "Acme",
                new BigDecimal("-0.5"), CandidateStatus.NEW, "ENG", "https://example.com/cv.pdf",
                "Clean notes", List.of("Java"), null
        );
        assertThat(validator.validate(negativeExp))
                .extracting(v -> v.getPropertyPath().toString())
                .contains("yearsExperience");
    }

    private CandidateRequest requestWith(String firstName, String lastName, String phone) {
        return new CandidateRequest(
                firstName,
                lastName,
                "valid.user@example.com",
                phone,
                "Engineer",
                "Acme",
                new BigDecimal("4.0"),
                CandidateStatus.NEW,
                "ENG",
                "https://example.com/cv.pdf",
                "Clean notes",
                List.of("Java"),
                null
        );
    }
}
