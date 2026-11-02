package com.mockwallet.infrastructure.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(Login login, Pin pin) {

    /** Failed logins: per (phone, IP) and per phone across all IPs, in one window. */
    public record Login(int maxFailuresPerPhoneIp, int maxFailuresPerPhone, Duration window) {
        public Login {
            requirePositive(maxFailuresPerPhoneIp, "login.max-failures-per-phone-ip");
            requirePositive(maxFailuresPerPhone, "login.max-failures-per-phone");
            requirePositive(window, "login.window");
        }
    }

    /** Wrong PINs per user; reaching the limit locks PIN checks for {@code lock}. */
    public record Pin(int maxFailures, Duration lock) {
        public Pin {
            requirePositive(maxFailures, "pin.max-failures");
            requirePositive(lock, "pin.lock");
        }
    }

    private static void requirePositive(int v, String name) {
        if (v <= 0) throw new IllegalStateException("app.rate-limit." + name + " must be > 0");
    }

    private static void requirePositive(Duration d, String name) {
        if (d == null || d.isZero() || d.isNegative()) throw new IllegalStateException("app.rate-limit." + name + " must be > 0");
    }
}
