package com.mockwallet.infrastructure.outbox;

import java.util.UUID;

/** Module boundary for publishing integration events (transaction module -> RabbitMQ). */
public interface OutboxService {

    /**
     * Stores the event in the CALLER's transaction (propagation MANDATORY): it is published only
     * if that transaction commits, and never if it rolls back. Never talks to the broker itself.
     *
     * @return the event id (also the AMQP messageId the consumers deduplicate on)
     */
    UUID append(OutboxMessage message);

    /**
     * Same guarantees, delivered by the webhook dispatcher to one merchant endpoint
     * (destination WEBHOOK, webhook_endpoint_id set) instead of RabbitMQ.
     */
    UUID appendWebhook(UUID webhookEndpointId, OutboxMessage message);
}
