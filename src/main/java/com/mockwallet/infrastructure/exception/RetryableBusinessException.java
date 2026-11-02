package com.mockwallet.infrastructure.exception;

import lombok.Getter;

import java.time.Duration;

/** A BusinessException the client may retry later: the handler adds a Retry-After header. */
@Getter
public class RetryableBusinessException extends BusinessException {

    private final Duration retryAfter;

    public RetryableBusinessException(ErrorCode code, Duration retryAfter) {
        super(code);
        this.retryAfter = retryAfter;
    }

    /** Retry-After is whole seconds; round up so the client never retries too early. */
    public long retryAfterSeconds() {
        long ms = retryAfter.toMillis();
        return Math.max(1, (ms + 999) / 1000);
    }

    public static RetryableBusinessException tooManyAttempts(Duration retryAfter) {
        return new RetryableBusinessException(ErrorCode.TOO_MANY_ATTEMPTS, retryAfter);
    }

    public static RetryableBusinessException securityCheckUnavailable() {
        return new RetryableBusinessException(ErrorCode.SECURITY_CHECK_UNAVAILABLE, Duration.ofSeconds(30));
    }
}
