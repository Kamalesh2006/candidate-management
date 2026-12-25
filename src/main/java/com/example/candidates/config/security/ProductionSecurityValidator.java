package com.example.candidates.config.security;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Fails fast on startup in production if required database or RBAC secrets are missing,
 * too short, or still set to known development/example values.
 */
@Component
@Profile("prod")
public class ProductionSecurityValidator implements InitializingBean {

    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final Set<String> FORBIDDEN_DEFAULTS = Set.of(
            "admin123",
            "hr123",
            "recruiter123",
            "interviewer123",
            "change_me_local",
            "change_admin_password",
            "change_hr_password",
            "change_recruiter_password",
            "change_interviewer_password"
    );

    private final String dbUsername;
    private final String dbPassword;
    private final Map<String, String> rolePasswords;

    public ProductionSecurityValidator(
            @Value("${spring.datasource.username:}") String dbUsername,
            @Value("${spring.datasource.password:}") String dbPassword,
            @Value("${app.security.admin.password:}") String adminPassword,
            @Value("${app.security.hr.password:}") String hrPassword,
            @Value("${app.security.recruiter.password:}") String recruiterPassword,
            @Value("${app.security.interviewer.password:}") String interviewerPassword
    ) {
        this.dbUsername = dbUsername;
        this.dbPassword = dbPassword;
        this.rolePasswords = new LinkedHashMap<>();
        this.rolePasswords.put("APP_ADMIN_PASSWORD", adminPassword);
        this.rolePasswords.put("APP_HR_PASSWORD", hrPassword);
        this.rolePasswords.put("APP_RECRUITER_PASSWORD", recruiterPassword);
        this.rolePasswords.put("APP_INTERVIEWER_PASSWORD", interviewerPassword);
    }

    @Override
    public void afterPropertiesSet() {
        validateRequired("DB_USERNAME", dbUsername);
        validateStrongSecret("DB_PASSWORD", dbPassword);
        rolePasswords.forEach(this::validateStrongSecret);
    }

    private void validateRequired(String envName, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "Production startup aborted: required environment variable '" + envName + "' is not set."
            );
        }
    }

    private void validateStrongSecret(String envName, String value) {
        validateRequired(envName, value);
        String trimmed = value.trim();
        if (FORBIDDEN_DEFAULTS.contains(trimmed)) {
            throw new IllegalStateException(
                    "Production startup aborted: '" + envName + "' must not use a demo or placeholder password."
            );
        }
        if (trimmed.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException(
                    "Production startup aborted: '" + envName + "' must be at least " + MIN_PASSWORD_LENGTH + " characters."
            );
        }
    }
}
