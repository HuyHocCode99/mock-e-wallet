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
 * At most 5 PIN attempts per user per 30 minutes; a correct PIN clears the count.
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

    /**
     * Counts this PIN attempt BEFORE BCrypt and refuses it beyond the limit (429 + Retry-After).
     * Counting first (not "check, verify, then count the failure") keeps the limit under
     * concurrency: 100 parallel wrong PINs get exactly 5 BCrypt checks, not 100 (Task 20, F2).
     * Redis down: fail closed (503).
     */
    void beginAttempt(UUID userId) {
        FailureCounter.Attempt attempt;
        try {
            attempt = counter.attempt(key(userId), limits.maxFailures(), limits.lock(), limits.lock());
        } catch (RateLimiterUnavailableException e) {
            log.error("PIN rate limiter unavailable, failing closed");
            throw RetryableBusinessException.securityCheckUnavailable();
        }
        if (!attempt.allowed()) {
            throw RetryableBusinessException.tooManyAttempts(attempt.retryAfter());
        }
    }

    /** A correct PIN clears the count (the attempt itself was counted by beginAttempt). */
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
