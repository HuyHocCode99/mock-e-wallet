package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.idempotency.IdempotentResult;

/** Same contract as TransferResult: stored status + body, replay flag, typed data. */
public record ReversalResult(int httpStatus, JsonNode body, boolean replayed, ReversalResponse response) implements IdempotentResult {
}
