package com.mockwallet.webhook.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** A merchant's webhook URL. The signing secret is stored AES-GCM encrypted, never in clear and never hashed. */
@Entity
@Table(name = "webhook_endpoints")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WebhookEndpoint {

    /** Assigned before insert: it is the AES-GCM associated data of the encrypted secret. */
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "url", nullable = false, length = 2048)
    private String url;

    /** "v1:" + Base64(nonce || ciphertext || tag), see WebhookSecretCipher. */
    @Column(name = "secret_encrypted", nullable = false, columnDefinition = "text")
    private String secretEncrypted;

    /**
     * The secret replaced by the last rotation, same encryption (AAD = id), kept until
     * previousSecretExpiresAt so deliveries also carry X-Signature-Previous. Both null when no grace period.
     */
    @Column(name = "previous_secret_encrypted", columnDefinition = "text")
    private String previousSecretEncrypted;

    @Column(name = "previous_secret_expires_at")
    private Instant previousSecretExpiresAt;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures;

    @Column(name = "last_success_at")
    private Instant lastSuccessAt;

    @Column(name = "last_failure_at")
    private Instant lastFailureAt;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;
}
