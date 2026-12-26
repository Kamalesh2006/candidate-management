package com.example.candidates.service.scheduler;

import com.example.candidates.domain.outbox.OutboxEvent;
import com.example.candidates.repository.outbox.OutboxEventRepository;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class MultiPodLockingIntegrationTest {

    @Autowired
    private LockProvider lockProvider;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void shedLockAllowsOnlyOnePodToHoldCleanupLockAtATime() {
        String lockName = "test-lock-" + UUID.randomUUID().toString().substring(0, 8);
        LockConfiguration config = new LockConfiguration(
                Instant.now(), lockName, Duration.ofMinutes(2), Duration.ofSeconds(1)
        );

        Optional<SimpleLock> podA = lockProvider.lock(config);
        assertThat(podA).isPresent();

        // Second pod attempting to acquire the same lock immediately is skipped.
        Optional<SimpleLock> podB = lockProvider.lock(config);
        assertThat(podB).isEmpty();

        podA.get().unlock();
    }

    @Test
    void skipLockedOutboxClaimLeasesRowsSoSecondPollCannotReclaimThem() {
        Instant now = Instant.now();
        String eventId = UUID.randomUUID().toString();

        OutboxEvent saved = transactionTemplate.execute(status ->
                outboxEventRepository.save(new OutboxEvent(
                        eventId,
                        "CANDIDATE",
                        42L,
                        "CANDIDATE_CREATED",
                        "{\"eventId\":\"" + eventId + "\"}",
                        now.minusSeconds(5)
                ))
        );
        assertThat(saved).isNotNull();

        try {
            // First poll claims and leases the row for 30 seconds.
            List<OutboxEvent> firstClaim = transactionTemplate.execute(status -> {
                List<OutboxEvent> rows = outboxEventRepository.findReadyEventsForUpdateSkipLocked(now, 10);
                rows.forEach(r -> r.leaseUntil(now.plusSeconds(30)));
                outboxEventRepository.saveAll(rows);
                return rows;
            });
            assertThat(firstClaim).extracting(OutboxEvent::getEventId).contains(eventId);

            // Second poll running immediately does not pick up the leased row.
            List<OutboxEvent> secondClaim = transactionTemplate.execute(status ->
                    outboxEventRepository.findReadyEventsForUpdateSkipLocked(now, 10)
            );
            assertThat(secondClaim).extracting(OutboxEvent::getEventId).doesNotContain(eventId);
        } finally {
            outboxEventRepository.deleteById(saved.getId());
        }
    }
}
