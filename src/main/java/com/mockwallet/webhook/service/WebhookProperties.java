package com.mockwallet.webhook.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "app.webhook")
public record WebhookProperties(String encryptionKey, boolean allowHttp, List<String> ssrfExemptHosts,
                                int maxEndpointsPerMerchant, int disableAfterFailures, Dispatcher dispatcher) {

    public record Dispatcher(boolean enabled, Duration fixedDelay, int batchSize, int maxAttempts,
                             Duration baseBackoff, Duration maxBackoff, Duration connectTimeout,
                             Duration requestTimeout) {
    }

    public WebhookProperties {
        ssrfExemptHosts = ssrfExemptHosts == null ? List.of() : List.copyOf(ssrfExemptHosts);
        if (maxEndpointsPerMerchant < 1 || disableAfterFailures < 1 || dispatcher == null
                || dispatcher.batchSize() < 1 || dispatcher.maxAttempts() < 1
                || !positive(dispatcher.baseBackoff()) || !positive(dispatcher.maxBackoff())
                || !positive(dispatcher.connectTimeout()) || !positive(dispatcher.requestTimeout())) {
            throw new IllegalStateException("Invalid app.webhook.* configuration");
        }
        // A batch is sent concurrently and must end well before the outbox recovery (2 min) calls it stuck.
        if (dispatcher.requestTimeout().compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalStateException("app.webhook.dispatcher.request-timeout must be <= 30s");
        }
    }

    private static boolean positive(Duration d) {
        return d != null && !d.isNegative() && !d.isZero();
    }
}
