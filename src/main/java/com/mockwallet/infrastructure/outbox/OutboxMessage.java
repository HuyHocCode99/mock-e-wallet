package com.mockwallet.infrastructure.outbox;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;
import java.util.UUID;

/**
 * What a module asks to publish. {@code data} must hold only what consumers need:
 * no balances, phone numbers, free-text descriptions, PINs or tokens.
 */
public record OutboxMessage(String aggregateType, UUID aggregateId, String eventType, String routingKey, JsonNode data) {

    public OutboxMessage {
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
        requireLength(aggregateType, 50, "aggregateType");
        requireLength(eventType, 100, "eventType");
        requireLength(routingKey, 150, "routingKey");
    }

    private static void requireLength(String value, int max, String name) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(name + " must be 1-" + max + " characters");
        }
    }
}
