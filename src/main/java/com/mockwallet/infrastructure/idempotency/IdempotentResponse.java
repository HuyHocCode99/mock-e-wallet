package com.mockwallet.infrastructure.idempotency;

import com.fasterxml.jackson.databind.JsonNode;

/** Exact status + body to send; replayed = served from idempotency_keys. Mapping to HTTP: {@link IdempotentResult}. */
public record IdempotentResponse(int httpStatus, JsonNode body, boolean replayed) implements IdempotentResult {
}
