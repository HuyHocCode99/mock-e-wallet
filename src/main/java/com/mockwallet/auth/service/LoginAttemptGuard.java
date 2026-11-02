package com.mockwallet.auth.service;

import com.mockwallet.infrastructure.exception.RetryableBusinessException;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.infrastructure.ratelimit.FailureCounter;
import com.mockwallet.infrastructure.ratelimit.RateLimitProperties;
import com.mockwallet.infrastructure.ratelimit.RateLimiterUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Two layers of failed-login limits:
 * <ul>
 *   <li>phone + IP (5 / 15 min): the main brake; failures from an attacker's IP do not
 *       lock the real owner out when they log in from their own IP;</li>
 *   <li>phone only, all IPs (20 / 15 min): stops a botnet from spreading guesses over
 *       many IPs. Still a possible lockout, but it costs the attacker 20 tries and lasts 15 min.</li>
 * </ul>
 * Counted for unknown phones too, so limits do not reveal whether an account exists.
 * Redis down: FAIL OPEN (log and allow). Passwords are high-entropy, BCrypt slows each try,
 * and money still needs the PIN, whose limiter fails closed.
 */
@Slf4j
@Component
class LoginAttemptGuard {

    private final FailureCounter counter;
    private final RateLimitProperties.Login limits;

    LoginAttemptGuard(FailureCounter counter, RateLimitProperties properties) {
        this.counter = counter;
        this.limits = properties.login();
    }

    /** Throws 429 before any BCrypt work if either layer is locked. */
    void checkAllowed(String phone, String ip) {
        try {
            Duration a = counter.lockedFor(phoneIpKey(phone, ip), limits.maxFailuresPerPhoneIp());
            Duration b = counter.lockedFor(phoneKey(phone), limits.maxFailuresPerPhone());
            Duration wait = a.compareTo(b) >= 0 ? a : b;
            if (!wait.isZero()) {
                throw RetryableBusinessException.tooManyAttempts(wait);
            }
        } catch (RateLimiterUnavailableException e) {
            log.warn("Login rate limiter unavailable, failing open");
        }
    }

    void recordFailure(String phone, String ip) {
        try {
            counter.recordFailure(phoneIpKey(phone, ip), limits.maxFailuresPerPhoneIp(), limits.window(), limits.window());
            counter.recordFailure(phoneKey(phone), limits.maxFailuresPerPhone(), limits.window(), limits.window());
        } catch (RateLimiterUnavailableException e) {
            log.warn("Login rate limiter unavailable, failure not counted");
        }
    }

    /** Clears only the phone+IP layer: clearing the phone layer would hand a distributed attacker fresh tries. */
    void recordSuccess(String phone, String ip) {
        try {
            counter.reset(phoneIpKey(phone, ip));
        } catch (RateLimiterUnavailableException e) {
            log.warn("Login rate limiter unavailable, counter not reset");
        }
    }

    // Keys are hashed: no phone numbers (PII) in Redis, and a fixed key length for IPv6.
    static String phoneIpKey(String phone, String ip) {
        return "rl:login:pi:" + RequestHasher.sha256Hex(phone + "|" + ip);
    }

    static String phoneKey(String phone) {
        return "rl:login:p:" + RequestHasher.sha256Hex(phone);
    }
}
