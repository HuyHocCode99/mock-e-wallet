package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.idempotency.IdempotentResult;

/**
 * What the API must send back. httpStatus + body are exactly what was stored in
 * idempotency_keys, so a replay returns the same status and the same JSON.
 *
 * @param response the same data as body.data, typed, for Java callers
 */
public record TransferResult(int httpStatus, JsonNode body, boolean replayed, TransferResponse response) implements IdempotentResult {
}
