package com.example.candidates.validation.phone;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.util.regex.Pattern;

public class PhoneNumberValidator implements ConstraintValidator<ValidPhone, String> {

    private static final Pattern ALLOWED_CHARS = Pattern.compile("^\\+?[0-9()\\-.\\s]+$");

    private int minDigits = 7;
    private int maxDigits = 15;

    @Override
    public void initialize(ValidPhone annotation) {
        this.minDigits = annotation.minDigits();
        this.maxDigits = annotation.maxDigits();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isEmpty()) {
            return true;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        if (!ALLOWED_CHARS.matcher(trimmed).matches()) {
            return false;
        }
        if (!hasBalancedParentheses(trimmed)) {
            return false;
        }
        int digits = countDigits(trimmed);
        return digits >= minDigits && digits <= maxDigits;
    }

    private boolean hasBalancedParentheses(String input) {
        int depth = 0;
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (ch == '(') {
                depth++;
                if (depth > 1) {
                    return false;
                }
            } else if (ch == ')') {
                depth--;
                if (depth < 0) {
                    return false;
                }
            }
        }
        return depth == 0;
    }

    private int countDigits(String input) {
        int count = 0;
        for (int i = 0; i < input.length(); i++) {
            if (Character.isDigit(input.charAt(i))) {
                count++;
            }
        }
        return count;
    }
}
