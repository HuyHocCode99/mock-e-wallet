package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.idempotency.IdempotentResult;

/** Same contract as {@link TransferResult}: stored status + body, replay flag, typed data. */
public record CashResult(int httpStatus, JsonNode body, boolean replayed, CashResponse response) implements IdempotentResult {
}
