package com.mockwallet.webhook.dto;

/**
 * Create / rotate answer. {@code secret} is filled ONLY in the first response; the copy kept for
 * idempotent replays (idempotency_keys.response_body, plain JSONB for 24 h) has it set to null.
 */
public record WebhookSecretResponse(WebhookEndpointView endpoint, String secret, String secretNote) {
}
