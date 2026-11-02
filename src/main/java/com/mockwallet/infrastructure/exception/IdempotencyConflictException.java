package com.mockwallet.infrastructure.exception;

/**
 * Thrown when an X-Idempotency-Key is either reused with a different payload
 * (IDEMPOTENCY_KEY_REUSED) or its first request is still running (IDEMPOTENCY_IN_PROGRESS).
 */
public class IdempotencyConflictException extends BusinessException {

    public IdempotencyConflictException(ErrorCode errorCode) {
        super(requireIdempotencyCode(errorCode));
    }

    public static IdempotencyConflictException keyReused() {
        return new IdempotencyConflictException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    public static IdempotencyConflictException inProgress() {
        return new IdempotencyConflictException(ErrorCode.IDEMPOTENCY_IN_PROGRESS);
    }

    private static ErrorCode requireIdempotencyCode(ErrorCode code) {
        if (code != ErrorCode.IDEMPOTENCY_KEY_REUSED && code != ErrorCode.IDEMPOTENCY_IN_PROGRESS) {
            throw new IllegalArgumentException("Not an idempotency error code: " + code);
        }
        return code;
    }
}
