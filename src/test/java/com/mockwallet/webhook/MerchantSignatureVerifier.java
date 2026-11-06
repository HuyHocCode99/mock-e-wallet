package com.mockwallet.webhook;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/**
 * What a MERCHANT runs on its side (copy of the example in docs/merchant-webhooks.md). Kept in the
 * test sources so the documented code is compiled and exercised against real deliveries.
 */
public final class MerchantSignatureVerifier {

    /** Requests older (or newer) than this are rejected: a captured request cannot be replayed later. */
    public static final Duration TOLERANCE = Duration.ofMinutes(5);

    private MerchantSignatureVerifier() {
    }

    /**
     * @param secret          the "whsec_..." secret received once when the endpoint was created/rotated
     * @param timestampHeader value of X-Timestamp (unix seconds)
     * @param signatureHeader value of X-Signature (hex)
     * @param rawBody         the request body EXACTLY as received (bytes), not re-serialized JSON
     */
    public static boolean verify(String secret, String timestampHeader, String signatureHeader, byte[] rawBody, Instant now) {
        if (secret == null || timestampHeader == null || signatureHeader == null || rawBody == null) {
            return false;
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader);
        } catch (NumberFormatException e) {
            return false;
        }
        if (Math.abs(now.getEpochSecond() - timestamp) > TOLERANCE.getSeconds()) {
            return false;   // replayed or badly delayed
        }
        byte[] expected;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestampHeader + ".").getBytes(StandardCharsets.UTF_8));
            expected = mac.doFinal(rawBody);
        } catch (GeneralSecurityException e) {
            return false;
        }
        byte[] given;
        try {
            given = HexFormat.of().parseHex(signatureHeader);
        } catch (IllegalArgumentException e) {
            return false;
        }
        // Constant time: equals()/Arrays.equals stop at the first different byte, and that timing
        // difference lets an attacker guess a valid signature byte by byte.
        return MessageDigest.isEqual(expected, given);
    }

    /**
     * During a secret rotation (grace period) each delivery carries X-Signature (new secret) AND
     * X-Signature-Previous (old secret). Whatever secret this merchant has configured right now,
     * one of the two matches, so deploying the new secret never rejects a webhook.
     */
    public static boolean verifyAny(String secret, String timestampHeader, String signatureHeader,
                                    String previousSignatureHeader, byte[] rawBody, Instant now) {
        return verify(secret, timestampHeader, signatureHeader, rawBody, now)
                || (previousSignatureHeader != null && verify(secret, timestampHeader, previousSignatureHeader, rawBody, now));
    }
}
