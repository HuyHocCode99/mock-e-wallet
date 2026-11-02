package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Keyset position (created_at, id) of the last item of a page, encoded as opaque Base64URL.
 * Opaque so clients do not build or depend on it. Tampering is harmless: the query is always
 * restricted to the caller's own wallet; a forged cursor can only move inside their history.
 */
record HistoryCursor(Instant createdAt, UUID id) {

    private static final String SEPARATOR = "|";

    String encode() {
        String raw = createdAt.toString() + SEPARATOR + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static HistoryCursor decode(String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            int sep = raw.indexOf(SEPARATOR);
            if (sep <= 0) {
                throw invalid();
            }
            return new HistoryCursor(Instant.parse(raw.substring(0, sep)), UUID.fromString(raw.substring(sep + 1)));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid cursor");
    }
}
