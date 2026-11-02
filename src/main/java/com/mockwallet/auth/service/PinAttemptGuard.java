package com.mockwallet.auth.service;

import com.mockwallet.infrastructure.exception.RetryableBusinessException;
import com.mockwallet.infrastructure.ratelimit.FailureCounter;
import com.mockwallet.infrastructure.ratelimit.RateLimitProperties;
import com.mockwallet.infrastructure.ratelimit.RateLimiterUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * 5 wrong PINs lock PIN checks for that user for 30 minutes; a correct PIN clears the count.
 * Shared by transfer PIN checks AND "change PIN" (current PIN), so neither is a free oracle.
 * Redis down: FAIL CLOSED (503). The PIN is the last guard before money moves, and
 * ~40 minutes of unlimited guessing is enough to find a 6-digit PIN.
 */
@Slf4j
@Component
class PinAttemptGuard {

    private final FailureCounter counter;
    private final RateLimitProperties.Pin limits;

    PinAttemptGuard(FailureCounter counter, RateLimitProperties properties) {
        this.counter = counter;
        this.limits = properties.pin();
    }

    void checkAllowed(UUID userId) {
        Duration wait;
        try {
            wait = counter.lockedFor(key(userId), limits.maxFailures());
        } catch (RateLimiterUnavailableException e) {
            log.error("PIN rate limiter unavailable, failing closed");
            throw RetryableBusinessException.securityCheckUnavailable();
        }
        if (!wait.isZero()) {
            throw RetryableBusinessException.tooManyAttempts(wait);
        }
    }

    void recordFailure(UUID userId) {
        try {
            counter.recordFailure(key(userId), limits.maxFailures(), limits.lock(), limits.lock());
        } catch (RateLimiterUnavailableException e) {
            // The request fails anyway (wrong PIN); the check above already fails closed.
            log.error("PIN rate limiter unavailable, failure not counted");
        }
    }

    void recordSuccess(UUID userId) {
        try {
            counter.reset(key(userId));
        } catch (RateLimiterUnavailableException e) {
            log.warn("PIN rate limiter unavailable, counter not reset");
        }
    }

    static String key(UUID userId) {
        return "rl:pin:" + userId;
    }
}
