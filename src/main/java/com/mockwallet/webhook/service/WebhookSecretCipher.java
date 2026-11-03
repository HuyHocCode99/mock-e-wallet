package com.mockwallet.webhook.service;

import com.mockwallet.infrastructure.security.SecretKeys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/**
 * Encrypts webhook signing secrets at rest with AES-256-GCM (JDK javax.crypto only).
 * <ul>
 *   <li>Encrypt, not hash: the dispatcher needs the original secret to sign every delivery.</li>
 *   <li>Fresh random 96-bit nonce per encryption: reusing a nonce with the same GCM key leaks the
 *       XOR of plaintexts and lets an attacker forge tags.</li>
 *   <li>AAD = endpoint id: a ciphertext copied into another row fails to decrypt.</li>
 *   <li>The 128-bit tag detects any modification of the stored value.</li>
 * </ul>
 * Stored format: "v1:" + Base64(nonce || ciphertext+tag); the version allows key rotation later.
 * Error messages never contain the secret or the key.
 */
@Component
public class WebhookSecretCipher {

    private static final String VERSION_PREFIX = "v1:";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public WebhookSecretCipher(WebhookProperties properties) {
        this(SecretKeys.require(properties.encryptionKey(), "WEBHOOK_ENC_KEY"));
    }

    WebhookSecretCipher(byte[] keyBytes) {
        if (keyBytes == null || keyBytes.length != 32) {
            throw new IllegalStateException("WEBHOOK_ENC_KEY must be exactly 256 bits (openssl rand -base64 32)");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    public String encrypt(String secret, UUID endpointId) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(endpointId));
            byte[] sealed = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(nonce.length + sealed.length).put(nonce).put(sealed).array();
            return VERSION_PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Webhook secret encryption failed");
        }
    }

    public String decrypt(String stored, UUID endpointId) {
        if (stored == null || !stored.startsWith(VERSION_PREFIX)) {
            throw new IllegalStateException("Unsupported webhook secret format");
        }
        try {
            byte[] in = Base64.getDecoder().decode(stored.substring(VERSION_PREFIX.length()));
            if (in.length <= NONCE_BYTES) {
                throw new IllegalStateException("Webhook secret cannot be decrypted");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, NONCE_BYTES));
            cipher.updateAAD(aad(endpointId));
            byte[] plain = cipher.doFinal(in, NONCE_BYTES, in.length - NONCE_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Wrong WEBHOOK_ENC_KEY, row tampered with, or copied from another endpoint.
            throw new IllegalStateException("Webhook secret cannot be decrypted");
        }
    }

    private static byte[] aad(UUID endpointId) {
        return ("webhook-endpoint:" + endpointId).getBytes(StandardCharsets.UTF_8);
    }
}
