package com.mockwallet.webhook.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * X-Signature = hex(HMAC-SHA256(secret, X-Timestamp + "." + body)).
 * The timestamp is INSIDE the signed bytes: a captured request replayed later keeps its old
 * timestamp (changing it breaks the signature), so the merchant rejects it as too old.
 */
public final class WebhookSigner {

    public static final String SIGNATURE_HEADER = "X-Signature";
    /** Same scheme with the previous secret, sent only during the grace period after a rotation. */
    public static final String PREVIOUS_SIGNATURE_HEADER = "X-Signature-Previous";
    public static final String TIMESTAMP_HEADER = "X-Timestamp";
    public static final String EVENT_ID_HEADER = "X-Event-Id";
    static final String SECRET_PREFIX = "whsec_";
    private static final int SECRET_BYTES = 32;   // 256 bits from SecureRandom

    private WebhookSigner() {
    }

    /** @param secret the full secret string as shown to the merchant (including "whsec_"), UTF-8 */
    public static String sign(String secret, long timestampSeconds, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestampSeconds + "." + body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    static String newSecret(SecureRandom random) {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return SECRET_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
