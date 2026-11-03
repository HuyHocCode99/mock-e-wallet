package com.mockwallet.webhook.dto;

import com.mockwallet.webhook.entity.WebhookEndpoint;

import java.time.Instant;
import java.util.UUID;

/** Never contains the secret. */
public record WebhookEndpointView(UUID id, String url, boolean active, int consecutiveFailures,
                                  Instant lastSuccessAt, Instant lastFailureAt, Instant createdAt) {

    public static WebhookEndpointView of(WebhookEndpoint e) {
        return new WebhookEndpointView(e.getId(), e.getUrl(), e.isActive(), e.getConsecutiveFailures(),
                e.getLastSuccessAt(), e.getLastFailureAt(), e.getCreatedAt());
    }
}
