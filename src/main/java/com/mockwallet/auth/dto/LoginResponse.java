package com.mockwallet.auth.dto;

import java.time.Instant;

/**
 * Token pair returned by login and refresh. accessToken: JWT, short-lived (expiresIn seconds).
 * refreshToken: opaque, single-use (each refresh returns a new one), valid until refreshExpiresAt.
 * Sent with Cache-Control: no-store.
 */
public record LoginResponse(String accessToken, String tokenType, long expiresIn, Instant expiresAt,
                            String refreshToken, Instant refreshExpiresAt) {

    /** Never print the tokens. */
    @Override
    public String toString() {
        return "LoginResponse[tokenType=" + tokenType + ", expiresAt=" + expiresAt + ", refreshExpiresAt=" + refreshExpiresAt + "]";
    }
}
