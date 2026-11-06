package com.mockwallet.webhook.service;

import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

import java.net.URI;
import java.util.UUID;

/**
 * NOT transactional: validating the URL means a DNS lookup (network, possibly seconds), which must
 * not run while a database transaction is open (rule 5). Same pattern as TransferFacade.
 */
@Component
@RequiredArgsConstructor
public class MerchantWebhookFacade {

    private final WebhookUrlGuard urlGuard;
    private final MerchantWebhookService service;

    public IdempotentResponse create(UUID merchantId, String url, String idempotencyKey) {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "MerchantWebhookFacade must not run inside a transaction (DNS lookup)");
        URI validated = urlGuard.validateForRegistration(url);
        return service.create(merchantId, validated, idempotencyKey);
    }

    /** The stored URL is checked again (it may resolve to a private address by now), then enabled. */
    public IdempotentResponse enable(UUID merchantId, UUID endpointId, String idempotencyKey) {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "MerchantWebhookFacade must not run inside a transaction (DNS lookup)");
        URI validated = urlGuard.validateForRegistration(service.ownedUrl(merchantId, endpointId));
        return service.enable(merchantId, endpointId, validated, idempotencyKey);
    }
}
