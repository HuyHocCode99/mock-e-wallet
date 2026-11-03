package com.mockwallet.infrastructure.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.outbox")
public record OutboxProperties(Relay relay, Recovery recovery, Cleanup cleanup) {

    public record Relay(boolean enabled, Duration fixedDelay, int batchSize, int maxAttempts,
                        Duration baseBackoff, Duration maxBackoff, Duration confirmTimeout) {
    }

    public record Recovery(Duration fixedDelay, Duration processingTimeout) {
    }

    public record Cleanup(Duration fixedDelay, Duration retention, int batchSize) {
    }

    public OutboxProperties {
        if (relay == null || recovery == null || cleanup == null
                || relay.batchSize() < 1 || relay.maxAttempts() < 1
                || !positive(relay.baseBackoff()) || !positive(relay.maxBackoff())
                || relay.maxBackoff().compareTo(relay.baseBackoff()) < 0
                || !positive(relay.confirmTimeout()) || !positive(recovery.processingTimeout())
                || !positive(cleanup.retention()) || cleanup.batchSize() < 1) {
            throw new IllegalStateException("Invalid app.outbox.* configuration");
        }
        // A healthy relay must finish (publish + wait for confirms + record) long before recovery
        // would call its rows "stuck", or every slow batch would be published twice.
        if (recovery.processingTimeout().compareTo(relay.confirmTimeout().multipliedBy(3)) < 0) {
            throw new IllegalStateException("app.outbox.recovery.processing-timeout must be >= 3 x relay.confirm-timeout");
        }
    }

    private static boolean positive(Duration d) {
        return d != null && !d.isNegative() && !d.isZero();
    }
}
