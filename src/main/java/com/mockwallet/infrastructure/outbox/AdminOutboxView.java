package com.mockwallet.infrastructure.outbox;

import java.time.Instant;
import java.util.UUID;

/** Admin view of an outbox row. The payload is left out: ids, status and the error are enough to act. */
public record AdminOutboxView(UUID id, String destination, UUID webhookEndpointId, String aggregateType,
                              UUID aggregateId, String eventType, String routingKey, String status, int attempts,
                              Instant nextAttemptAt, Instant publishedAt, String lastError, Instant createdAt,
                              Instant updatedAt) {

    static AdminOutboxView of(OutboxEvent e) {
        return new AdminOutboxView(e.getId(), e.getDestination().name(), e.getWebhookEndpointId(), e.getAggregateType(),
                e.getAggregateId(), e.getEventType(), e.getRoutingKey(), e.getStatus().name(), e.getAttempts(),
                e.getNextAttemptAt(), e.getPublishedAt(), e.getLastError(), e.getCreatedAt(), e.getUpdatedAt());
    }
}
