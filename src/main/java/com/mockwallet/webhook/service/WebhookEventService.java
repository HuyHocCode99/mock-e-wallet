package com.mockwallet.webhook.service;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Map;
import java.util.UUID;

/** Module boundary: lets the transaction module notify merchants without touching webhook tables. */
public interface WebhookEventService {

    /**
     * Inside the caller's (money) transaction, propagation MANDATORY: for every ACTIVE endpoint of
     * each user in {@code dataByUser}, writes one WEBHOOK outbox row carrying that user's data.
     * Users without endpoints (almost everybody) cost one indexed query and nothing else.
     */
    void enqueue(String eventType, String aggregateType, UUID aggregateId, Map<UUID, ObjectNode> dataByUser);
}
