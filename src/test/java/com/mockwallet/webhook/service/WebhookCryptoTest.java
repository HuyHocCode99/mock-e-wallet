package com.mockwallet.webhook.service;

import com.mockwallet.webhook.MerchantSignatureVerifier;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookCryptoTest {

    private static final byte[] KEY = new byte[32];   // fixed test key (all zero bytes)

    // ------------------------------------------------------------------ signature

    @Test
    void signatureMatchesAnIndependentImplementation() {
        // Expected value computed with Python: hmac.new(b"whsec_test", b"1700000000." + body, sha256).hexdigest()
        String body = "{\"amount\":\"250.0000\",\"note\":\"cà phê\"}";
        assertThat(WebhookSigner.sign("whsec_test", 1_700_000_000L, body))
                .isEqualTo("9b6d22bcd86d17004122b529cc3b73af973e4d759404f6cc1eab899cceb87efe");
    }

    @Test
    void merchantVerifierAcceptsOnlyAFreshUntamperedRequest() {
        String body = "{\"eventId\":\"e1\"}";
        long ts = 1_700_000_000L;
        String sig = WebhookSigner.sign("whsec_abc", ts, body);
        byte[] raw = body.getBytes(StandardCharsets.UTF_8);
        Instant now = Instant.ofEpochSecond(ts + 30);

        assertThat(MerchantSignatureVerifier.verify("whsec_abc", "" + ts, sig, raw, now)).isTrue();
        assertThat(MerchantSignatureVerifier.verify("whsec_other", "" + ts, sig, raw, now)).isFalse();      // wrong secret
        assertThat(MerchantSignatureVerifier.verify("whsec_abc", "" + ts, sig,
                "{\"eventId\":\"e2\"}".getBytes(StandardCharsets.UTF_8), now)).isFalse();                       // body changed
        assertThat(MerchantSignatureVerifier.verify("whsec_abc", "" + (ts + 60), sig, raw, now)).isFalse(); // timestamp changed
        assertThat(MerchantSignatureVerifier.verify("whsec_abc", "" + ts, sig, raw,
                Instant.ofEpochSecond(ts + 600))).isFalse();                                                    // replayed 10 min later
        assertThat(MerchantSignatureVerifier.verify("whsec_abc", "" + ts, "zz", raw, now)).isFalse();       // not hex
    }

    @Test
    void secretsAreLongRandomAndDistinct() {
        SecureRandom random = new SecureRandom();
        String a = WebhookSigner.newSecret(random);
        String b = WebhookSigner.newSecret(random);
        assertThat(a).startsWith("whsec_").hasSize("whsec_".length() + 43);   // 32 bytes, Base64url
        assertThat(a).isNotEqualTo(b);
    }

    // ------------------------------------------------------------------ AES-GCM at rest

    @Test
    void encryptsWithAFreshNonceAndDecryptsBack() {
        WebhookSecretCipher cipher = new WebhookSecretCipher(KEY);
        UUID id = UUID.randomUUID();
        String first = cipher.encrypt("whsec_secret", id);
        String second = cipher.encrypt("whsec_secret", id);

        assertThat(first).startsWith("v1:").doesNotContain("whsec_secret");
        assertThat(first).isNotEqualTo(second);   // random nonce: same plaintext, different ciphertext
        assertThat(cipher.decrypt(first, id)).isEqualTo("whsec_secret");
        assertThat(cipher.decrypt(second, id)).isEqualTo("whsec_secret");
    }

    @Test
    void refusesACiphertextCopiedToAnotherEndpointTamperedOrUnderAnotherKey() {
        WebhookSecretCipher cipher = new WebhookSecretCipher(KEY);
        UUID id = UUID.randomUUID();
        String stored = cipher.encrypt("whsec_secret", id);

        assertThatThrownBy(() -> cipher.decrypt(stored, UUID.randomUUID()))         // AAD = endpoint id
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("whsec");
        char last = stored.charAt(stored.length() - 2);
        String tampered = stored.substring(0, stored.length() - 2) + (last == 'A' ? 'B' : 'A') + stored.charAt(stored.length() - 1);
        assertThatThrownBy(() -> cipher.decrypt(tampered, id)).isInstanceOf(IllegalStateException.class);   // GCM tag
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        assertThatThrownBy(() -> new WebhookSecretCipher(otherKey).decrypt(stored, id)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keyMustBeExactly256Bits() {
        assertThatThrownBy(() -> new WebhookSecretCipher(new byte[16])).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new WebhookSecretCipher(new byte[64])).isInstanceOf(IllegalStateException.class);
    }
}
