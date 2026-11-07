package com.mockwallet.auth.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * app.auth.refresh-token.*
 * @param ttl         lifetime of one refresh token (each refresh issues a new one with a new ttl)
 * @param reuseGrace  a ROTATED token presented again within this window is treated as a lost
 *                    response / parallel refresh of the same app (401 only), later as theft
 *                    (the whole family is revoked)
 */
@ConfigurationProperties(prefix = "app.auth.refresh-token")
public record RefreshTokenProperties(Duration ttl, Duration reuseGrace) {

    public RefreshTokenProperties {
        if (ttl == null || ttl.compareTo(Duration.ofMinutes(30)) < 0 || ttl.compareTo(Duration.ofDays(90)) > 0) {
            throw new IllegalStateException("app.auth.refresh-token.ttl must be between 30 minutes and 90 days");
        }
        if (reuseGrace == null || reuseGrace.isNegative() || reuseGrace.compareTo(Duration.ofMinutes(1)) > 0) {
            throw new IllegalStateException("app.auth.refresh-token.reuse-grace must be between 0 and 1 minute");
        }
    }
}
