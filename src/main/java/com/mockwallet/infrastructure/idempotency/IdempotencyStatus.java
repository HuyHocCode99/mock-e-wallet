package com.mockwallet.infrastructure.idempotency;

/** Must match ck_idem_status. */
public enum IdempotencyStatus { IN_PROGRESS, COMPLETED, FAILED }
