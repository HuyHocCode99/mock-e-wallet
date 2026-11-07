package com.mockwallet.webhook.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.infrastructure.idempotency.StoredResponse;
import com.mockwallet.infrastructure.outbox.OutboxDeliveries;
import com.mockwallet.webhook.dto.WebhookEndpointView;
import com.mockwallet.webhook.dto.WebhookSecretResponse;
import com.mockwallet.webhook.entity.WebhookEndpoint;
import com.mockwallet.webhook.repository.WebhookEndpointRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Merchant webhook endpoints. The URL arrives ALREADY validated (DNS lookup) by
 * {@link MerchantWebhookFacade}, outside this transaction.
 */
@Service
@RequiredArgsConstructor
public class MerchantWebhookService {

    static final int MAX_GRACE_HOURS = 72;
    private static final String SHOWN_ONCE = "Store this secret now: it is shown only once.";
    private static final String NOT_REPLAYED =
            "The secret was returned only in the first response to this request. Rotate it if it was lost.";

    private final WebhookEndpointRepository repository;
    private final EntityManager entityManager;
    private final WebhookSecretCipher cipher;
    private final WebhookProperties properties;
    private final IdempotencyService idempotencyService;
    private final OutboxDeliveries outboxDeliveries;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Transactional(readOnly = true)
    public List<WebhookEndpointView> list(UUID merchantId) {
        return repository.findByUserIdOrderByCreatedAtAsc(merchantId).stream().map(WebhookEndpointView::of).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse create(UUID merchantId, URI validatedUrl, String idempotencyKey) {
        requireKey(idempotencyKey);
        String hash = RequestHasher.sha256Hex(String.join("|", "WEBHOOK_CREATE", validatedUrl.toString()));
        Optional<StoredResponse> stored = idempotencyService.claim(merchantId, idempotencyKey, hash);
        if (stored.isPresent()) {
            return new IdempotentResponse(stored.get().status(), stored.get().body(), true);
        }
        repository.lockQuota("webhook-quota:" + merchantId);   // parallel creates count one after another (F4)
        if (repository.countByUserId(merchantId) >= properties.maxEndpointsPerMerchant()) {
            throw new BusinessException(ErrorCode.WEBHOOK_LIMIT_REACHED,
                    "At most " + properties.maxEndpointsPerMerchant() + " webhook endpoints per merchant");
        }

        UUID id = UUID.randomUUID();
        String secret = WebhookSigner.newSecret(random);
        WebhookEndpoint endpoint = WebhookEndpoint.builder()
                .id(id)
                .userId(merchantId)
                .url(validatedUrl.toString())
                .secretEncrypted(cipher.encrypt(secret, id))
                .active(true)
                .consecutiveFailures(0)
                .build();
        entityManager.persist(endpoint);   // assigned id: persist, not save (which would SELECT first)
        entityManager.flush();
        entityManager.refresh(endpoint);   // created_at / updated_at come from the database
        return secretResponse(merchantId, idempotencyKey, 201, "Webhook endpoint created", endpoint, secret);
    }

    /**
     * New secret at once. With graceHours > 0 the replaced secret is kept (still encrypted, same AAD)
     * until now + graceHours: deliveries then carry X-Signature (new) AND X-Signature-Previous (old),
     * so the merchant can deploy the new secret without rejecting anything. graceHours = 0 cuts the
     * old secret off immediately (use it when the old one leaked). Rotating again during a grace
     * period replaces the previous secret: only the last two are ever valid.
     * Deliveries still pending are signed at send time, so they use the secrets valid then.
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse rotateSecret(UUID merchantId, UUID endpointId, int graceHours, String idempotencyKey) {
        requireKey(idempotencyKey);
        if (graceHours < 0 || graceHours > MAX_GRACE_HOURS) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "graceHours must be between 0 and " + MAX_GRACE_HOURS);
        }
        String hash = RequestHasher.sha256Hex(String.join("|", "WEBHOOK_ROTATE", endpointId.toString(),
                Integer.toString(graceHours)));
        Optional<StoredResponse> stored = idempotencyService.claim(merchantId, idempotencyKey, hash);
        if (stored.isPresent()) {
            return new IdempotentResponse(stored.get().status(), stored.get().body(), true);
        }
        // FOR UPDATE: two concurrent rotations must not both keep "the current secret" as previous.
        WebhookEndpoint endpoint = repository.findOwnedForUpdate(endpointId, merchantId)
                .orElseThrow(() -> new NotFoundException("Webhook endpoint not found"));   // others' ids: 404 too
        if (graceHours > 0) {
            endpoint.setPreviousSecretEncrypted(endpoint.getSecretEncrypted());   // same id = same AAD: no re-encryption
            endpoint.setPreviousSecretExpiresAt(clock.instant().plus(Duration.ofHours(graceHours)));
        } else {
            endpoint.setPreviousSecretEncrypted(null);
            endpoint.setPreviousSecretExpiresAt(null);
        }
        String secret = WebhookSigner.newSecret(random);
        endpoint.setSecretEncrypted(cipher.encrypt(secret, endpointId));
        return secretResponse(merchantId, idempotencyKey, 200, "Webhook secret rotated", endpoint, secret);
    }

    /** URL of one of the merchant's endpoints, for MerchantWebhookFacade to re-validate before enabling. */
    @Transactional(readOnly = true)
    public String ownedUrl(UUID merchantId, UUID endpointId) {
        return repository.findByIdAndUserId(endpointId, merchantId)
                .orElseThrow(() -> new NotFoundException("Webhook endpoint not found"))
                .getUrl();
    }

    /**
     * Switches an endpoint (back) on, typically after it disabled itself (disable-after-failures),
     * and resets consecutive_failures. The URL was re-validated by the facade just before (DNS,
     * outside this transaction); if it changed meanwhile, the request is refused.
     * Deliveries dropped while it was off stay FAILED (an admin can requeue them).
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse enable(UUID merchantId, UUID endpointId, URI validatedUrl, String idempotencyKey) {
        String hash = RequestHasher.sha256Hex(String.join("|", "WEBHOOK_ENABLE", endpointId.toString()));
        return idempotencyService.execute(merchantId, idempotencyKey, hash, 200, () -> {
            WebhookEndpoint endpoint = repository.findOwnedForUpdate(endpointId, merchantId)
                    .orElseThrow(() -> new NotFoundException("Webhook endpoint not found"));
            if (!endpoint.getUrl().equals(validatedUrl.toString())) {
                throw new BusinessException(ErrorCode.DATA_CONFLICT, "The endpoint changed meanwhile, please retry");
            }
            endpoint.setActive(true);
            endpoint.setConsecutiveFailures(0);
            return ApiResponse.success("Webhook endpoint enabled", WebhookEndpointView.of(endpoint));
        });
    }

    /** Deletes the endpoint and every delivery of it still in the outbox (FK). */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse delete(UUID merchantId, UUID endpointId, String idempotencyKey) {
        String hash = RequestHasher.sha256Hex(String.join("|", "WEBHOOK_DELETE", endpointId.toString()));
        return idempotencyService.execute(merchantId, idempotencyKey, hash, 200, () -> {
            // FOR UPDATE first: payments referencing it (FOR KEY SHARE) finish before we delete.
            WebhookEndpoint endpoint = repository.findOwnedForUpdate(endpointId, merchantId)
                    .orElseThrow(() -> new NotFoundException("Webhook endpoint not found"));
            int dropped = outboxDeliveries.deleteForWebhookEndpoint(endpointId);
            repository.delete(endpoint);
            return ApiResponse.success("Webhook endpoint deleted", Map.of("id", endpointId, "droppedDeliveries", dropped));
        });
    }

    /** Full body to the caller; a copy WITHOUT the secret is what the idempotency table keeps. */
    private IdempotentResponse secretResponse(UUID merchantId, String key, int status, String message,
                                              WebhookEndpoint endpoint, String secret) {
        WebhookEndpointView view = WebhookEndpointView.of(endpoint);
        JsonNode full = objectMapper.valueToTree(ApiResponse.success(message, new WebhookSecretResponse(view, secret, SHOWN_ONCE)));
        JsonNode redacted = objectMapper.valueToTree(ApiResponse.success(message, new WebhookSecretResponse(view, null, NOT_REPLAYED)));
        idempotencyService.complete(merchantId, key, null, status, redacted);
        return new IdempotentResponse(status, full, false);
    }

    private static void requireKey(String key) {
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "X-Idempotency-Key must be 1-128 characters");
        }
    }
}
