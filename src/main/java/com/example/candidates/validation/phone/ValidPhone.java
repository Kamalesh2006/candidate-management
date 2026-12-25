package com.example.candidates.validation.phone;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates optional phone numbers against practical E.164 rules:
 * optional leading '+', allowed separators (space, '-', '.', balanced parentheses),
 * and between 7 and 15 digits total.
 */
@Documented
@Constraint(validatedBy = PhoneNumberValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidPhone {

    String message() default "Phone must contain {minDigits} to {maxDigits} digits, optional leading '+', and balanced parentheses only";

    int minDigits() default 7;

    int maxDigits() default 15;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
