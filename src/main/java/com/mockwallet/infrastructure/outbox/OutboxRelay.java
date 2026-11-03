package com.mockwallet.infrastructure.outbox;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Moves committed outbox rows to RabbitMQ in three steps, each with its own short transaction
 * (or none):
 * <ol>
 *   <li>claim: PENDING -> PROCESSING with FOR UPDATE SKIP LOCKED, commit (locks held for ms);</li>
 *   <li>publish OUTSIDE any transaction and wait for broker confirms (network time, no locks);</li>
 *   <li>record: PUBLISHED, or attempts + 1 and next_attempt_at = now + exponential backoff,
 *       or FAILED after max-attempts.</li>
 * </ol>
 * Crash between 1 and 3: the row stays PROCESSING and {@link #recoverStuck()} releases it after
 * the processing timeout. Crash after the broker confirmed but before 3: the event is published
 * again later. Delivery is therefore AT-LEAST-ONCE and consumers must deduplicate on the event id.
 */
@Slf4j
@Component
public class OutboxRelay {

    private final OutboxEventRepository repository;
    private final OutboxPublisher publisher;
    private final OutboxProperties properties;
    private final TransactionTemplate tx;

    public OutboxRelay(OutboxEventRepository repository, OutboxPublisher publisher, OutboxProperties properties,
                       PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.publisher = publisher;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** @return how many rows were claimed (a full batch means more may be waiting) */
    public int relayBatch() {
        return relayBatch(properties.relay().batchSize());
    }

    int relayBatch(int batchSize) {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "OutboxRelay must not run inside a transaction: publishing would hold row locks during network I/O");
        OutboxProperties.Relay relay = properties.relay();

        // 1. Claim (short transaction, committed before any network call)
        List<ClaimedEvent> claimed = tx.execute(s ->
                repository.claimBatch(OutboxDestination.RABBITMQ.name(), batchSize).stream().map(ClaimedEvent::from).toList());
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }

        // 2. Publish, no transaction open
        List<OutboxPublisher.Result> results = publisher.publish(claimed, relay.confirmTimeout());

        // 3. Record the outcome (short transaction)
        Map<UUID, ClaimedEvent> byId = claimed.stream()
                .collect(Collectors.toMap(ClaimedEvent::id, Function.identity()));
        int[] counts = tx.execute(s -> {
            int published = 0;
            int failed = 0;
            int fenced = 0;
            for (OutboxPublisher.Result r : results) {
                ClaimedEvent e = byId.get(r.eventId());
                int updated;
                if (r.published()) {
                    updated = repository.markPublished(e.id(), e.attempts());
                    published++;
                } else {
                    Duration delay = backoff(e.attempts() + 1, relay.baseBackoff(), relay.maxBackoff(),
                            ThreadLocalRandom.current().nextDouble());
                    updated = repository.markFailed(e.id(), e.attempts(), relay.maxAttempts(),
                            delay.toMillis() / 1000.0, r.error());
                    failed++;
                }
                if (updated == 0) {
                    fenced++;   // recovered as stuck meanwhile: the newer state wins
                }
            }
            return new int[] {published, failed, fenced};
        });

        if (counts[1] > 0 || counts[2] > 0) {
            // Counts only: never the payload.
            log.warn("Outbox: {} published, {} failed (retry with backoff), {} skipped (claim recovered by another run)",
                    counts[0], counts[1], counts[2]);
        } else {
            log.debug("Outbox: {} published", counts[0]);
        }
        return claimed.size();
    }

    /** Releases rows left in PROCESSING by an instance that died between claim and result. */
    public int recoverStuck() {
        return recoverStuck(properties.recovery().processingTimeout());
    }

    int recoverStuck(Duration processingTimeout) {
        Integer recovered = tx.execute(s -> repository.recoverStuck(
                processingTimeout.toMillis() / 1000.0, properties.relay().maxAttempts()));
        int n = recovered == null ? 0 : recovered;
        if (n > 0) {
            log.warn("Outbox: released {} row(s) stuck in PROCESSING for more than {}", n, processingTimeout);
        }
        return n;
    }

    /**
     * Delay before retry number {@code failedAttempts} (1-based): base * 2^(n-1), capped at max,
     * then +/-20% jitter so rows that failed together (broker restart) do not retry in lock step.
     *
     * @param random a value in [0, 1)
     */
    public static Duration backoff(int failedAttempts, Duration base, Duration max, double random) {
        int exponent = Math.min(Math.max(failedAttempts, 1) - 1, 30);
        long baseMillis = base.toMillis();
        long maxMillis = max.toMillis();
        long raw = baseMillis > (maxMillis >> exponent) ? maxMillis : Math.min(maxMillis, baseMillis << exponent);
        double jitter = 0.8 + 0.4 * random;
        return Duration.ofMillis(Math.round(raw * jitter));
    }
}
