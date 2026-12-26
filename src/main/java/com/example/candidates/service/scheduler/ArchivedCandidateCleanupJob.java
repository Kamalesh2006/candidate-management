package com.example.candidates.service.scheduler;

import com.example.candidates.config.cache.RedisCacheConfig;
import com.example.candidates.repository.candidate.CandidateRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Periodically purges soft-deleted (archived) candidates whose retention window has expired.
 *
 * <p>Lifecycle:
 * <ol>
 *   <li>DELETE /api/v1/candidates/{id} archives the record (is_archived=true, archived_at=now).</li>
 *   <li>Within the retention window (default 30 days), HR/ADMIN can restore it via POST .../restore.</li>
 *   <li>Once archived_at is older than retentionDays, this job permanently deletes it in small batches.</li>
 * </ol>
 *
 * <p>Production note: plain {@code @Scheduled} executes on every app node in a multi-instance
 * deployment. At scale, wrap this job with ShedLock (DB-backed lock) or trigger it from a single
 * Kubernetes CronJob so only one node runs the purge per cycle.
 */
@Service
public class ArchivedCandidateCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(ArchivedCandidateCleanupJob.class);

    private final CandidateRepository candidateRepository;
    private final CacheManager cacheManager;
    private final TransactionTemplate transactionTemplate;
    private final int retentionDays;
    private final int batchSize;
    private final Clock clock;

    @Autowired
    public ArchivedCandidateCleanupJob(
            CandidateRepository candidateRepository,
            CacheManager cacheManager,
            TransactionTemplate transactionTemplate,
            @Value("${app.cleanup.retention-days:30}") int retentionDays,
            @Value("${app.cleanup.batch-size:100}") int batchSize
    ) {
        this(candidateRepository, cacheManager, transactionTemplate, retentionDays, batchSize, Clock.systemUTC());
    }

    ArchivedCandidateCleanupJob(
            CandidateRepository candidateRepository,
            CacheManager cacheManager,
            TransactionTemplate transactionTemplate,
            int retentionDays,
            int batchSize,
            Clock clock
    ) {
        if (retentionDays < 1) {
            throw new IllegalArgumentException("app.cleanup.retention-days must be at least 1.");
        }
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("app.cleanup.batch-size must be between 1 and 1000.");
        }
        this.candidateRepository = candidateRepository;
        this.cacheManager = cacheManager;
        this.transactionTemplate = transactionTemplate;
        this.retentionDays = retentionDays;
        this.batchSize = batchSize;
        this.clock = clock;
    }

    /**
     * Runs weekly on Sunday at 02:00 UTC by default.
     * Override via CLEANUP_CRON (e.g. "0 0 2 1 * *" for monthly on the 1st at 02:00 UTC).
     */
    @Scheduled(cron = "${app.cleanup.cron:0 0 2 * * SUN}", zone = "UTC")
    @SchedulerLock(name = "archivedCandidateCleanup", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void runScheduledPurge() {
        purgeExpiredArchivedCandidates();
    }

    public int purgeExpiredArchivedCandidates() {
        long startNanos = System.nanoTime();
        Instant cutoff = Instant.now(clock).minus(Duration.ofDays(retentionDays));
        int totalPurged = 0;

        while (true) {
            // Each batch commits in its own short transaction to avoid long MySQL locks.
            Integer deletedInBatch = transactionTemplate.execute(status -> {
                List<Long> expiredIds = candidateRepository.findExpiredArchivedIds(
                        cutoff, PageRequest.of(0, batchSize)
                );
                if (expiredIds.isEmpty()) {
                    return 0;
                }
                int deleted = candidateRepository.deleteArchivedByIds(expiredIds);
                evictCaches(expiredIds);
                return deleted;
            });

            int count = deletedInBatch != null ? deletedInBatch : 0;
            totalPurged += count;
            if (count < batchSize) {
                break;
            }
        }

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        log.info("CLEANUP purged={} retentionDays={} cutoff={} duration={}ms",
                totalPurged, retentionDays, cutoff, elapsedMs);
        return totalPurged;
    }

    private void evictCaches(List<Long> ids) {
        Cache candidatesCache = cacheManager.getCache(RedisCacheConfig.CANDIDATES_CACHE);
        Cache historyCache = cacheManager.getCache(RedisCacheConfig.DEPARTMENT_HISTORY_CACHE);
        for (Long id : ids) {
            if (candidatesCache != null) {
                candidatesCache.evict(id);
            }
            if (historyCache != null) {
                historyCache.evict(id);
            }
        }
    }
}
