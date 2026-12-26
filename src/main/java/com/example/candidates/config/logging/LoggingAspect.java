package com.example.candidates.config.logging;

import com.example.candidates.dto.candidate.CandidateCompensationRequest;
import com.example.candidates.dto.candidate.CandidateRequest;
import com.example.candidates.dto.filter.CandidateSearchCriteria;
import com.example.candidates.dto.filter.CandidateSearchRequest;
import com.example.candidates.dto.candidate.CandidateStatusUpdateRequest;
import com.example.candidates.dto.candidate.CandidateWhereaboutsRequest;
import com.example.candidates.dto.department.DepartmentTransferRequest;
import com.example.candidates.exception.domain.DuplicateResourceException;
import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Non-invasive Spring AOP logging aspect across controllers, services, and repositories.
 *
 * <p>Log level conventions (SLF4J/Logback -> java.util.logging equivalent):
 * <ul>
 *   <li>DEBUG (FINE)   - Method entry/exit traces, redacted arg metadata, and repository timings.</li>
 *   <li>INFO           - Concise per-request controller completion summary (zero PII/raw input).</li>
 *   <li>WARN           - Expected client/concurrency errors (400/404/409) and slow operations.</li>
 *   <li>ERROR (SEVERE) - Unexpected server/runtime failures requiring operator attention.</li>
 * </ul>
 *
 * <p>Privacy & safety rules:
 * <ul>
 *   <li>Never logs names, emails, phones, locations, salaries, notes, resume URLs, or raw search/filter text.</li>
 *   <li>Redacts email-like and phone-like values even if present inside exception messages.</li>
 *   <li>Never swallows, alters, or interferes with business logic or thrown exceptions.</li>
 * </ul>
 */
@Aspect
@Component
public class LoggingAspect {

    private static final Logger log = LoggerFactory.getLogger(LoggingAspect.class);

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PATTERN =
            Pattern.compile("\\+?[0-9][0-9()\\-\\s]{6,}[0-9]");

    private final long slowOperationThresholdMs;

    public LoggingAspect(@Value("${logging.aop.slow-threshold-ms:500}") long slowOperationThresholdMs) {
        this.slowOperationThresholdMs = slowOperationThresholdMs;
    }

    @Pointcut("within(com.example.candidates.controller..*)")
    void controllerLayer() {
    }

    @Pointcut("within(com.example.candidates.service..*)")
    void serviceLayer() {
    }

    // Use execution() on *Repository so Spring AOP matches Spring Data JPA dynamic proxies.
    @Pointcut("execution(* com.example.candidates.repository..*Repository.*(..))")
    void repositoryLayer() {
    }

    @Around("controllerLayer()")
    public Object logControllerLayer(ProceedingJoinPoint joinPoint) throws Throwable {
        String signature = formatSignature(joinPoint);
        if (log.isDebugEnabled()) {
            log.debug("ENTER {} args={}", signature, summarizeArgsSafe(joinPoint.getArgs()));
        }

        long startNanos = System.nanoTime();
        try {
            Object result = joinPoint.proceed();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            if (elapsedMs >= slowOperationThresholdMs) {
                log.warn("SLOW  {} outcome=OK duration={}ms (threshold={}ms)", signature, elapsedMs, slowOperationThresholdMs);
            } else {
                log.info("REQ   {} outcome=OK duration={}ms", signature, elapsedMs);
            }
            return result;
        } catch (Throwable ex) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            logControllerFailure(signature, elapsedMs, ex);
            throw ex;
        }
    }

    @Around("serviceLayer()")
    public Object logServiceLayer(ProceedingJoinPoint joinPoint) throws Throwable {
        String signature = formatSignature(joinPoint);
        if (log.isDebugEnabled()) {
            log.debug("ENTER {} args={}", signature, summarizeArgsSafe(joinPoint.getArgs()));
        }

        long startNanos = System.nanoTime();
        try {
            Object result = joinPoint.proceed();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            if (elapsedMs >= slowOperationThresholdMs) {
                log.warn("SLOW  {} duration={}ms (threshold={}ms)", signature, elapsedMs, slowOperationThresholdMs);
            } else if (log.isDebugEnabled()) {
                log.debug("EXIT  {} duration={}ms", signature, elapsedMs);
            }
            return result;
        } catch (Throwable ex) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            if (log.isDebugEnabled()) {
                log.debug("FAIL  {} after {}ms -> {}", signature, elapsedMs, ex.getClass().getSimpleName());
            }
            throw ex;
        }
    }

    @Around("repositoryLayer()")
    public Object logRepositoryLayer(ProceedingJoinPoint joinPoint) throws Throwable {
        String signature = formatSignature(joinPoint);
        long startNanos = System.nanoTime();
        try {
            Object result = joinPoint.proceed();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            if (elapsedMs >= slowOperationThresholdMs) {
                log.warn("SLOW  DB {} duration={}ms", signature, elapsedMs);
            } else if (log.isDebugEnabled()) {
                log.debug("DB    {} duration={}ms", signature, elapsedMs);
            }
            return result;
        } catch (Throwable ex) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            log.warn("DB_ERR {} after {}ms -> {}", signature, elapsedMs, ex.getClass().getSimpleName());
            throw ex;
        }
    }

    private void logControllerFailure(String signature, long elapsedMs, Throwable ex) {
        // Authoritative WARN/ERROR logging happens once inside GlobalExceptionHandler.
        if (log.isDebugEnabled()) {
            log.debug("REQ   {} outcome={} duration={}ms exception={}",
                    signature,
                    isExpectedClientException(ex) ? "CLIENT_ERROR" : "SERVER_ERROR",
                    elapsedMs,
                    ex.getClass().getSimpleName());
        }
    }

    private boolean isExpectedClientException(Throwable ex) {
        return ex instanceof ResourceNotFoundException
                || ex instanceof DuplicateResourceException
                || ex instanceof InvalidRequestException
                || ex instanceof ObjectOptimisticLockingFailureException
                || ex instanceof AccessDeniedException;
    }

    private String formatSignature(ProceedingJoinPoint joinPoint) {
        return joinPoint.getSignature().getDeclaringType().getSimpleName()
                + "." + joinPoint.getSignature().getName() + "()";
    }

    private String summarizeArgsSafe(Object[] args) {
        try {
            if (args == null || args.length == 0) {
                return "[]";
            }
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < args.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(summarizeSingleArg(args[i]));
            }
            return sb.append(']').toString();
        } catch (RuntimeException ex) {
            return "[unavailable]";
        }
    }

    private String summarizeSingleArg(Object arg) {
        if (arg == null) {
            return "null";
        }
        if (arg instanceof CandidateRequest req) {
            int skillCount = req.skills() != null ? req.skills().size() : 0;
            return "CandidateRequest[status=" + req.status()
                    + ", skills=" + skillCount
                    + ", hasExpectedVersion=" + (req.expectedVersion() != null) + "]";
        }
        if (arg instanceof CandidateStatusUpdateRequest req) {
            return "CandidateStatusUpdateRequest[status=" + req.status()
                    + ", hasExpectedVersion=" + (req.expectedVersion() != null) + "]";
        }
        if (arg instanceof CandidateWhereaboutsRequest req) {
            return "CandidateWhereaboutsRequest[workMode=" + req.workMode()
                    + ", hasAddress=" + (req.addressLine() != null && !req.addressLine().isBlank()) + "]";
        }
        if (arg instanceof CandidateCompensationRequest req) {
            return "CandidateCompensationRequest[hasCurrent=" + (req.currentSalary() != null)
                    + ", hasExpected=" + (req.expectedSalary() != null) + "]";
        }
        if (arg instanceof DepartmentTransferRequest req) {
            return "DepartmentTransferRequest[hasTargetDept=" + (req.departmentCode() != null && !req.departmentCode().isBlank())
                    + ", hasEffectiveDate=" + (req.effectiveDate() != null) + "]";
        }
        if (arg instanceof CandidateSearchRequest req) {
            int filterCount = req.filterBy() != null ? req.filterBy().size() : 0;
            int sortCount = req.sort() != null ? req.sort().size() : 0;
            return "CandidateSearchRequest[hasSearch=" + (req.search() != null && !req.search().isBlank())
                    + ", filters=" + filterCount
                    + ", sort=" + sortCount
                    + ", page=" + req.page()
                    + ", size=" + req.size() + "]";
        }
        if (arg instanceof CandidateSearchCriteria c) {
            int statusCount = c.statuses() != null ? c.statuses().size() : 0;
            int skillCount = c.skills() != null ? c.skills().size() : 0;
            int dynamicCount = c.dynamicFilters() != null ? c.dynamicFilters().size() : 0;
            return "CandidateSearchCriteria[hasQuery=" + (c.query() != null && !c.query().isBlank())
                    + ", statuses=" + statusCount
                    + ", hasLocation=" + (c.location() != null && !c.location().isBlank())
                    + ", skills=" + skillCount
                    + ", dynamicFilters=" + dynamicCount
                    + ", includeArchived=" + c.includeArchived() + "]";
        }
        if (arg instanceof HttpServletRequest req) {
            return "HttpServletRequest[" + req.getMethod() + " " + req.getRequestURI() + "]";
        }
        if (arg instanceof MultipartFile file) {
            return "MultipartFile[size=" + file.getSize() + "]";
        }
        if (arg instanceof String[] arr) {
            return "String[][count=" + arr.length + "]";
        }
        if (arg instanceof Collection<?> collection) {
            return collection.getClass().getSimpleName() + "[size=" + collection.size() + "]";
        }
        // Never log raw string or monetary values because they may carry PII or compensation data.
        if (arg instanceof String) {
            return "String[redacted]";
        }
        if (arg instanceof BigDecimal) {
            return "Decimal[redacted]";
        }
        if (arg instanceof Long || arg instanceof Integer || arg instanceof Boolean || arg instanceof Enum<?>) {
            return arg.toString();
        }
        return arg.getClass().getSimpleName();
    }

    // Make public so GlobalExceptionHandler can reuse the same email/phone/CRLF redactor.
    public static String redactSensitive(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return "n/a";
        }
        String singleLine = rawMessage.replace('\r', ' ').replace('\n', ' ');
        String maskedEmails = EMAIL_PATTERN.matcher(singleLine).replaceAll("[REDACTED_EMAIL]");
        return PHONE_PATTERN.matcher(maskedEmails).replaceAll("[REDACTED_PHONE]");
    }
}
