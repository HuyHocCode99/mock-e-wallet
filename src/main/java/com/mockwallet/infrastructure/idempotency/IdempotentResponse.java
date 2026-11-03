package com.mockwallet.infrastructure.idempotency;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Exact status + body to send; replayed = served from idempotency_keys. */
public record IdempotentResponse(int httpStatus, JsonNode body, boolean replayed) {

    public static final String REPLAYED_HEADER = "X-Idempotency-Replayed";

    public ResponseEntity<JsonNode> toResponseEntity() {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(httpStatus).contentType(MediaType.APPLICATION_JSON);
        if (replayed) {
            builder.header(REPLAYED_HEADER, "true");
        }
        return builder.body(body);
    }
}
