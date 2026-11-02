package com.mockwallet.infrastructure.idempotency;

import com.fasterxml.jackson.databind.JsonNode;

/** Response saved for a COMPLETED key, replayed verbatim on retries. */
public record StoredResponse(int status, JsonNode body) {
}
