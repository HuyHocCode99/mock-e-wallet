package com.mockwallet.infrastructure.outbox;

/** Where the relay delivers the row. WEBHOOK rows belong to the merchant webhook extension (not built yet). */
public enum OutboxDestination {
    RABBITMQ, WEBHOOK
}
