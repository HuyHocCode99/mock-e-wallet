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
     * New secret immediately; the old one stops working at once (one secret column). Deliveries
     * still pending are signed at send time, so they will carry the new secret.
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse rotateSecret(UUID merchantId, UUID endpointId, String idempotencyKey) {
        requireKey(idempotencyKey);
        String hash = RequestHasher.sha256Hex(String.join("|", "WEBHOOK_ROTATE", endpointId.toString()));
        Optional<StoredResponse> stored = idempotencyService.claim(merchantId, idempotencyKey, hash);
        if (stored.isPresent()) {
            return new IdempotentResponse(stored.get().status(), stored.get().body(), true);
        }
        WebhookEndpoint endpoint = repository.findByIdAndUserId(endpointId, merchantId)
                .orElseThrow(() -> new NotFoundException("Webhook endpoint not found"));   // others' ids: 404 too
        String secret = WebhookSigner.newSecret(random);
        endpoint.setSecretEncrypted(cipher.encrypt(secret, endpointId));
        return secretResponse(merchantId, idempotencyKey, 200, "Webhook secret rotated", endpoint, secret);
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
