package com.mockwallet.infrastructure.security;

import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Bound from app.jwt.*. Validated in the constructor, so a weak or missing secret
 * stops the application at startup instead of producing forgeable tokens.
 */
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(String secret, long expirationMs) {

    public static final int MIN_SECRET_BITS = 256; // RFC 7518 §3.2: HS256 key >= hash output size

    public JwtProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("app.jwt.secret (JWT_SECRET) is not set");
        }
        byte[] key;
        try {
            key = Decoders.BASE64.decode(secret.trim());
        } catch (DecodingException e) {
            throw new IllegalStateException("app.jwt.secret must be Base64-encoded");
        }
        if (key.length * 8 < MIN_SECRET_BITS) {
            throw new IllegalStateException("app.jwt.secret must be at least %d bits, got %d. Generate one with: openssl rand -base64 32"
                    .formatted(MIN_SECRET_BITS, key.length * 8));
        }
        if (expirationMs <= 0) {
            throw new IllegalStateException("app.jwt.expiration-ms must be > 0");
        }
    }

    public byte[] secretBytes() {
        return Decoders.BASE64.decode(secret.trim());
    }
}
