package com.example.candidates.service.scheduler;

import com.example.candidates.repository.idempotency.IdempotencyKeyRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Periodically removes expired {@code idempotency_keys} rows in bounded batches
 * so the table stays compact without imposing long MySQL write locks.
 */
@Service
public class IdempotencyKeyCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyCleanupJob.class);

    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;
    private final Clock clock;

    @Autowired
    public IdempotencyKeyCleanupJob(
            IdempotencyKeyRepository idempotencyKeyRepository,
            TransactionTemplate transactionTemplate,
            @Value("${app.idempotency.cleanup-batch-size:200}") int batchSize
    ) {
        this(idempotencyKeyRepository, transactionTemplate, batchSize, Clock.systemUTC());
    }

    IdempotencyKeyCleanupJob(
            IdempotencyKeyRepository idempotencyKeyRepository,
            TransactionTemplate transactionTemplate,
            int batchSize,
            Clock clock
    ) {
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("app.idempotency.cleanup-batch-size must be between 1 and 1000.");
        }
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.transactionTemplate = transactionTemplate;
        this.batchSize = batchSize;
        this.clock = clock;
    }

    @Scheduled(cron = "${app.idempotency.cleanup-cron:0 15 * * * *}", zone = "UTC")
    @SchedulerLock(name = "idempotencyKeyCleanup", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void runScheduledPurge() {
        purgeExpiredKeys();
    }

    public int purgeExpiredKeys() {
        long startNanos = System.nanoTime();
        Instant cutoff = Instant.now(clock);
        int totalPurged = 0;

        while (true) {
            Integer deletedInBatch = transactionTemplate.execute(status -> {
                List<Long> expiredIds = idempotencyKeyRepository.findExpiredIds(
                        cutoff, PageRequest.of(0, batchSize)
                );
                if (expiredIds.isEmpty()) {
                    return 0;
                }
                return idempotencyKeyRepository.deleteExpiredByIds(expiredIds, cutoff);
            });

            int count = deletedInBatch != null ? deletedInBatch : 0;
            totalPurged += count;
            if (count < batchSize) {
                break;
            }
        }

        if (totalPurged > 0) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            log.info("IDEMPOTENCY_CLEANUP purged={} cutoff={} duration={}ms", totalPurged, cutoff, elapsedMs);
        }
        return totalPurged;
    }
}
