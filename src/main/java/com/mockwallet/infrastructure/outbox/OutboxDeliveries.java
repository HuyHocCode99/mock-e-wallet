package com.mockwallet.infrastructure.outbox;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * The claim / record steps of the outbox, for relays living in other modules (the webhook
 * dispatcher). Same rules as {@link OutboxRelay}: claim in its own short transaction, deliver with
 * no transaction open, record the outcome in a second short transaction (fenced on attempts).
 */
@Component
@RequiredArgsConstructor
public class OutboxDeliveries {

    private final OutboxEventRepository repository;

    /** Own short transaction: PENDING -> PROCESSING with FOR UPDATE SKIP LOCKED. */
    @Transactional
    public List<ClaimedEvent> claim(OutboxDestination destination, int batchSize) {
        return repository.claimBatch(destination.name(), batchSize).stream().map(ClaimedEvent::from).toList();
    }

    /** @return false if the claim was taken away meanwhile (recovered as stuck, endpoint deleted) */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markDelivered(ClaimedEvent event) {
        return repository.markPublished(event.id(), event.attempts()) == 1;
    }

    /** attempts + 1, back to PENDING after {@code delay}, or FAILED once {@code maxAttempts} is reached. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markFailed(ClaimedEvent event, int maxAttempts, Duration delay, String error) {
        return repository.markFailed(event.id(), event.attempts(), maxAttempts, delay.toMillis() / 1000.0, error) == 1;
    }

    /** Drops every delivery (any status) of a webhook endpoint that is being deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteForWebhookEndpoint(UUID webhookEndpointId) {
        return repository.deleteByWebhookEndpoint(webhookEndpointId);
    }
}
