package com.mockwallet.infrastructure.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtService {

    static final String ISSUER = "mock-e-wallet";
    static final String ROLE_CLAIM = "role";

    private final SecretKey key;
    private final long expirationMs;
    private final JwtParser parser;

    public JwtService(JwtProperties properties) {
        this.key = Keys.hmacShaKeyFor(properties.secretBytes());
        this.expirationMs = properties.expirationMs();
        // verifyWith(SecretKey): only HMAC-signed tokens verified with OUR key are accepted.
        // Unsigned tokens ("alg":"none") are rejected by JJWT by default.
        this.parser = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(ISSUER)
                .build();
    }

    public IssuedToken issue(UUID userId, String role) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusMillis(expirationMs);
        String token = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .claim(ROLE_CLAIM, role)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        return new IssuedToken(token, expiresAt);
    }

    /** Verifies signature, issuer and expiry. Throws {@link JwtValidationException} with the reason. */
    public AuthenticatedUser parse(String token) {
        Claims claims;
        try {
            claims = parser.parseSignedClaims(token).getPayload();
        } catch (ExpiredJwtException e) {
            throw new JwtValidationException(JwtErrorType.EXPIRED, "Token expired", e);
        } catch (SignatureException e) {
            throw new JwtValidationException(JwtErrorType.INVALID_SIGNATURE, "Invalid token signature", e);
        } catch (JwtException | IllegalArgumentException e) {
            // MalformedJwtException, UnsupportedJwtException (e.g. alg=none), wrong issuer, empty token...
            throw new JwtValidationException(JwtErrorType.MALFORMED, "Malformed token", e);
        }

        String role = claims.get(ROLE_CLAIM, String.class);
        if (claims.getSubject() == null || role == null) {
            throw new JwtValidationException(JwtErrorType.MALFORMED, "Missing sub or role claim", null);
        }
        try {
            return new AuthenticatedUser(UUID.fromString(claims.getSubject()), role);
        } catch (IllegalArgumentException e) {
            throw new JwtValidationException(JwtErrorType.MALFORMED, "Subject is not a UUID", e);
        }
    }

    public record IssuedToken(String token, Instant expiresAt) {
    }
}
