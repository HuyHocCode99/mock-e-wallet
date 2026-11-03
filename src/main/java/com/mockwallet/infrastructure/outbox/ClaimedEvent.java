package com.mockwallet.infrastructure.outbox;

import java.util.UUID;

/**
 * A row the relay has moved to PROCESSING. {@code attempts} is the fencing token: every way out of
 * PROCESSING other than our own result (recovery, a newer claim after recovery) changes it, so a
 * slow instance can never overwrite a newer outcome.
 */
public record ClaimedEvent(UUID id, String routingKey, String eventType, UUID aggregateId, UUID webhookEndpointId,
                           String payload, int attempts) {

    static ClaimedEvent from(OutboxEventRepository.ClaimedRow row) {
        return new ClaimedEvent(row.getId(), row.getRoutingKey(), row.getEventType(), row.getAggregateId(),
                row.getWebhookEndpointId(), row.getPayload(), row.getAttempts());
    }
}
