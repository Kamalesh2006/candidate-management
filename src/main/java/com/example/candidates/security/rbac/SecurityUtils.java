package com.example.candidates.security.rbac;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;

/**
 * Central RBAC helper so salary, full address, and admin permissions share one source of truth.
 */
public final class SecurityUtils {

    public static final String ROLE_ADMIN = "ROLE_ADMIN";
    public static final String ROLE_HR = "ROLE_HR";
    public static final String ROLE_RECRUITER = "ROLE_RECRUITER";
    public static final String ROLE_INTERVIEWER = "ROLE_INTERVIEWER";

    private static final Set<String> PRIVILEGED_PII_ROLES = Set.of(ROLE_HR, ROLE_ADMIN);

    private SecurityUtils() {
    }

    public static boolean canViewCompensation() {
        return hasAnyAuthority(PRIVILEGED_PII_ROLES);
    }

    public static boolean canViewFullAddress() {
        return hasAnyAuthority(PRIVILEGED_PII_ROLES);
    }

    public static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null || auth.getName().isBlank()) {
            return "anonymous";
        }
        return auth.getName();
    }

    public static boolean hasAnyAuthority(Set<String> allowed) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return false;
        }
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if (allowed.contains(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }
}
