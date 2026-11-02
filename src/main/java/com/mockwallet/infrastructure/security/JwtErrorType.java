package com.mockwallet.infrastructure.security;

public enum JwtErrorType {
    /** Signature valid but exp is in the past. Client should log in again. */
    EXPIRED,
    /** Signature does not match our key (forged or signed with another secret). */
    INVALID_SIGNATURE,
    /** Not a parseable JWS, unsupported/unsigned ("alg":"none"), or bad claims. */
    MALFORMED
}
