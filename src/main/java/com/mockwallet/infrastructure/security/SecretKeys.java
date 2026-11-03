package com.mockwallet.infrastructure.security;

import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

/** HMAC keys from environment variables: Base64, >= 256 bits, checked at startup (fail fast). */
public final class SecretKeys {

    public static final int MIN_BITS = 256;

    private SecretKeys() {
    }

    public static byte[] require(String base64, String envName) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(envName + " is not set (generate one with: openssl rand -base64 32)");
        }
        byte[] key;
        try {
            key = Decoders.BASE64.decode(base64.trim());
        } catch (DecodingException e) {
            throw new IllegalStateException(envName + " must be Base64-encoded");
        }
        if (key.length * 8 < MIN_BITS) {
            throw new IllegalStateException(envName + " must be at least " + MIN_BITS + " bits");
        }
        return key;
    }

    /** HMAC-SHA256 as unpadded Base64URL (43 chars). */
    public static String hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 not available", e);
        }
    }

    /** Constant-time comparison (time does not depend on where the first difference is). */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
