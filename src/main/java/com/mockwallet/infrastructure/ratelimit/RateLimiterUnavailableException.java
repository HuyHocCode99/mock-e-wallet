package com.mockwallet.infrastructure.ratelimit;

/** Redis could not be reached. Each caller decides: fail open (login) or fail closed (PIN). */
public class RateLimiterUnavailableException extends RuntimeException {

    public RateLimiterUnavailableException(Throwable cause) {
        super("Rate limiter store unavailable", cause);
    }
}
