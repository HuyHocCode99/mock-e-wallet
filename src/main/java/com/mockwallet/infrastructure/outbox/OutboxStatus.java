package com.mockwallet.infrastructure.outbox;

/** Life cycle of an outbox row: PENDING -> PROCESSING -> PUBLISHED, or back to PENDING (retry) / FAILED. */
public enum OutboxStatus {
    PENDING, PROCESSING, PUBLISHED, FAILED
}
