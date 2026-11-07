package com.mockwallet.infrastructure.idempotency;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * An idempotent write as HTTP: the exact status and body to send, and whether they were served from
 * idempotency_keys (a replay). Implemented by {@link IdempotentResponse} and by the typed results of
 * the money services (TransferResult, CashResult, ReversalResult), so every controller turns them into
 * a response the same way and the two header names are defined once.
 */
public interface IdempotentResult {

    /** Request header carrying the client's key (1-128 characters). */
    String IDEMPOTENCY_HEADER = "X-Idempotency-Key";
    /** Response header present ("true") when the body is the stored response of an earlier request. */
    String REPLAYED_HEADER = "X-Idempotency-Replayed";

    int httpStatus();

    JsonNode body();

    boolean replayed();

    default ResponseEntity<JsonNode> toResponseEntity() {
        return toResponseEntity(null);
    }

    /** Same, with a Cache-Control (no-store for a response that carries a secret). */
    default ResponseEntity<JsonNode> toResponseEntity(CacheControl cacheControl) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(httpStatus()).contentType(MediaType.APPLICATION_JSON);
        if (cacheControl != null) {
            builder.cacheControl(cacheControl);
        }
        if (replayed()) {
            builder.header(REPLAYED_HEADER, "true");
        }
        return builder.body(body());
    }
}
