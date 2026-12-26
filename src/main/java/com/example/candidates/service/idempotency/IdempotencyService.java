package com.example.candidates.service.idempotency;

import com.example.candidates.domain.idempotency.IdempotencyKey;
import com.example.candidates.domain.idempotency.IdempotencyStatus;
import com.example.candidates.exception.domain.IdempotencyConflictException;
import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.ResourceNotFoundException;
import com.example.candidates.repository.idempotency.IdempotencyKeyRepository;
import com.example.candidates.security.rbac.SecurityUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Provides ACID, MySQL-backed idempotency for non-idempotent POST endpoints using
 * {@code Idempotency-Key}. Claiming the key, executing the action, and marking it
 * {@code COMPLETED} happen inside the exact same DB transaction so there is zero
 * crash/dual-write window and failed creates automatically release their key.
 */
@Service
public class IdempotencyService {

    public static final String HEADER_NAME = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotency-Replayed";
    public static final int MAX_KEY_LENGTH = 128;

    private static final Pattern VALID_KEY_PATTERN = Pattern.compile("^[\\x21-\\x7E]{1,128}$");
    private static final ObjectMapper CANONICAL_MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final Duration keyTtl;
    private final Clock clock;

    @Autowired
    public IdempotencyService(
            IdempotencyKeyRepository idempotencyKeyRepository,
            @Value("${app.idempotency.ttl:24h}") Duration keyTtl
    ) {
        this(idempotencyKeyRepository, keyTtl, Clock.systemUTC());
    }

    IdempotencyService(
            IdempotencyKeyRepository idempotencyKeyRepository,
            Duration keyTtl,
            Clock clock
    ) {
        if (keyTtl == null || keyTtl.isNegative() || keyTtl.isZero()) {
            throw new IllegalArgumentException("app.idempotency.ttl must be positive.");
        }
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.keyTtl = keyTtl;
        this.clock = clock;
    }

    @Transactional
    public <T> IdempotencyResult<T> execute(
            String rawKey,
            String endpoint,
            Object requestPayload,
            Supplier<T> creator,
            Function<T, Long> idExtractor,
            LongFunction<T> replayLoader
    ) {
        String key = validateAndTrimKey(rawKey);
        String actor = SecurityUtils.currentActor();
        String requestHash = sha256Hex(requestPayload);
        Instant now = Instant.now(clock);
        Instant expiresAt = now.plus(keyTtl);

        // Happy path: single atomic INSERT IGNORE claim with zero pre-SELECT overhead.
        int inserted = idempotencyKeyRepository.insertIgnore(actor, endpoint, key, requestHash, now, expiresAt);
        if (inserted == 1) {
            return createAndComplete(actor, endpoint, key, creator, idExtractor);
        }

        // Key already existed (either prior retry or concurrent in-flight request).
        // Current read (FOR SHARE on MySQL 8) bypasses REPEATABLE READ stale snapshots.
        IdempotencyKey existing = idempotencyKeyRepository.findByScopeForShare(actor, endpoint, key)
                .orElseThrow(() -> new IdempotencyConflictException(
                        HttpStatus.CONFLICT,
                        "Idempotency Conflict",
                        "Unable to verify Idempotency-Key state. Please retry.",
                        1
                ));

        if (existing.isExpired(now)) {
            idempotencyKeyRepository.deleteExpiredById(existing.getId(), now);
            idempotencyKeyRepository.flush();
            if (idempotencyKeyRepository.insertIgnore(actor, endpoint, key, requestHash, now, expiresAt) == 1) {
                return createAndComplete(actor, endpoint, key, creator, idExtractor);
            }
            existing = idempotencyKeyRepository.findByScopeForShare(actor, endpoint, key)
                    .orElseThrow(() -> new IdempotencyConflictException(
                            HttpStatus.CONFLICT,
                            "Idempotency Conflict",
                            "A request with this Idempotency-Key is currently being processed. Please retry shortly.",
                            1
                    ));
        }

        if (!existing.getRequestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Idempotency Key Reused With Different Payload",
                    "This Idempotency-Key was already used with a different request payload. Use a new key."
            );
        }

        if (existing.getStatus() == IdempotencyStatus.IN_PROGRESS) {
            throw new IdempotencyConflictException(
                    HttpStatus.CONFLICT,
                    "Request In Progress",
                    "A request with this Idempotency-Key is currently being processed. Please retry shortly.",
                    1
            );
        }

        Long resourceId = existing.getResourceId();
        if (resourceId == null) {
            throw new IdempotencyConflictException(
                    HttpStatus.CONFLICT,
                    "Idempotent Resource Removed",
                    "The resource previously created with this Idempotency-Key no longer exists."
            );
        }

        try {
            return new IdempotencyResult<>(replayLoader.apply(resourceId), true);
        } catch (ResourceNotFoundException ex) {
            throw new IdempotencyConflictException(
                    HttpStatus.CONFLICT,
                    "Idempotent Resource Removed",
                    "The resource previously created with this Idempotency-Key no longer exists."
            );
        }
    }

    private <T> IdempotencyResult<T> createAndComplete(
            String actor,
            String endpoint,
            String key,
            Supplier<T> creator,
            Function<T, Long> idExtractor
    ) {
        T created = creator.get();
        Long resourceId = idExtractor.apply(created);
        idempotencyKeyRepository.markCompleted(actor, endpoint, key, resourceId);
        return new IdempotencyResult<>(created, false);
    }

    private String validateAndTrimKey(String rawKey) {
        String trimmed = rawKey.trim();
        if (trimmed.isEmpty()) {
            throw new InvalidRequestException("Idempotency-Key header must not be blank.");
        }
        if (trimmed.length() > MAX_KEY_LENGTH || !VALID_KEY_PATTERN.matcher(trimmed).matches()) {
            throw new InvalidRequestException(
                    "Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " printable ASCII characters without spaces."
            );
        }
        return trimmed;
    }

    private String sha256Hex(Object payload) {
        try {
            byte[] json = CANONICAL_MAPPER.writeValueAsBytes(payload);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json);
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Failed to compute idempotency request hash.", ex);
        }
    }

    public record IdempotencyResult<T>(T body, boolean replayed) {
    }
}
