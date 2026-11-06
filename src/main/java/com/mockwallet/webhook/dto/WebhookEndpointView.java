package com.mockwallet.webhook.dto;

import com.mockwallet.webhook.entity.WebhookEndpoint;

import java.time.Instant;
import java.util.UUID;

/**
 * Never contains a secret. previousSecretExpiresAt: until then deliveries also carry
 * X-Signature-Previous (grace period of the last rotation); null when there is none.
 */
public record WebhookEndpointView(UUID id, String url, boolean active, int consecutiveFailures,
                                  Instant lastSuccessAt, Instant lastFailureAt, Instant previousSecretExpiresAt,
                                  Instant createdAt) {

    public static WebhookEndpointView of(WebhookEndpoint e) {
        return new WebhookEndpointView(e.getId(), e.getUrl(), e.isActive(), e.getConsecutiveFailures(),
                e.getLastSuccessAt(), e.getLastFailureAt(), e.getPreviousSecretExpiresAt(), e.getCreatedAt());
    }
}
