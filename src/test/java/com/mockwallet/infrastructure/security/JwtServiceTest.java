package com.mockwallet.infrastructure.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Encoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class JwtServiceTest {

    private static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }

    private final byte[] secret = randomBytes(32);
    private final SecretKey key = Keys.hmacShaKeyFor(secret);
    private final JwtService service = new JwtService(new JwtProperties(Encoders.BASE64.encode(secret), 900_000));

    private static JwtErrorType errorOf(Runnable r) {
        try {
            r.run();
        } catch (JwtValidationException e) {
            return e.getType();
        }
        throw new AssertionError("expected JwtValidationException");
    }

    @Test
    void issuedTokenParsesBackToSameUserAndRole() {
        UUID id = UUID.randomUUID();
        JwtService.IssuedToken t = service.issue(id, "USER");

        assertThat(service.parse(t.token())).isEqualTo(new AuthenticatedUser(id, "USER"));
        assertThat(t.expiresAt()).isBetween(Instant.now().plusSeconds(890), Instant.now().plusSeconds(901));
        // header says HS256
        String header = new String(Base64.getUrlDecoder().decode(t.token().split("\\.")[0]), StandardCharsets.UTF_8);
        assertThat(header).contains("\"alg\":\"HS256\"");
    }

    @Test
    void expiredTokenIsReportedAsExpired() {
        String expired = Jwts.builder().issuer(JwtService.ISSUER).subject(UUID.randomUUID().toString())
                .claim("role", "USER")
                .issuedAt(Date.from(Instant.now().minusSeconds(3600)))
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256).compact();

        assertThat(errorOf(() -> service.parse(expired))).isEqualTo(JwtErrorType.EXPIRED);
    }

    @Test
    void tokenSignedWithAnotherKeyIsInvalidSignature() {
        SecretKey attackerKey = Keys.hmacShaKeyFor(randomBytes(32));
        String forged = Jwts.builder().issuer(JwtService.ISSUER).subject(UUID.randomUUID().toString())
                .claim("role", "ADMIN").expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(attackerKey, Jwts.SIG.HS256).compact();

        assertThat(errorOf(() -> service.parse(forged))).isEqualTo(JwtErrorType.INVALID_SIGNATURE);
    }

    @Test
    void payloadEditedToAdminIsInvalidSignature() {
        String[] parts = service.issue(UUID.randomUUID(), "USER").token().split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String edited = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.replace("\"USER\"", "\"ADMIN\"").getBytes(StandardCharsets.UTF_8));

        assertThat(errorOf(() -> service.parse(parts[0] + "." + edited + "." + parts[2])))
                .isEqualTo(JwtErrorType.INVALID_SIGNATURE);
    }

    @Test
    void unsignedAlgNoneTokenIsRejected() {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes());
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"iss\":\"mock-e-wallet\",\"sub\":\"" + UUID.randomUUID() + "\",\"role\":\"ADMIN\"}").getBytes());

        assertThat(errorOf(() -> service.parse(header + "." + payload + "."))).isEqualTo(JwtErrorType.MALFORMED);
    }

    @Test
    void garbageAndWrongIssuerAreMalformed() {
        assertThat(errorOf(() -> service.parse("not.a.jwt"))).isEqualTo(JwtErrorType.MALFORMED);
        assertThat(errorOf(() -> service.parse(""))).isEqualTo(JwtErrorType.MALFORMED);
        String otherIssuer = Jwts.builder().issuer("someone-else").subject(UUID.randomUUID().toString())
                .claim("role", "USER").signWith(key, Jwts.SIG.HS256).compact();
        assertThat(errorOf(() -> service.parse(otherIssuer))).isEqualTo(JwtErrorType.MALFORMED);
    }

    @Test
    void secretShorterThan256BitsFailsFast() {
        String short128 = Encoders.BASE64.encode(randomBytes(16));
        assertThatThrownBy(() -> new JwtProperties(short128, 900_000))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("at least 256 bits");
        assertThatThrownBy(() -> new JwtProperties("change_me_base64_256bit_secret", 900_000))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties(null, 900_000)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("!!!not base64!!!", 900_000)).isInstanceOf(IllegalStateException.class);
    }
}
