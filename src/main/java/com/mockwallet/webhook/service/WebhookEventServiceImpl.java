package com.mockwallet.webhook.service;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.outbox.OutboxMessage;
import com.mockwallet.infrastructure.outbox.OutboxService;
import com.mockwallet.webhook.entity.WebhookEndpoint;
import com.mockwallet.webhook.repository.WebhookEndpointRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class WebhookEventServiceImpl implements WebhookEventService {

    private final WebhookEndpointRepository repository;
    private final OutboxService outboxService;
    private final UserQueryService userQueryService;

    @Override
    public void enqueue(String eventType, String aggregateType, UUID aggregateId, Map<UUID, ObjectNode> dataByUser) {
        if (dataByUser.isEmpty()) {
            return;
        }
        Map<UUID, Boolean> ownerIsMerchant = new HashMap<>();
        for (WebhookEndpoint endpoint : repository.findActiveByUserIdsForKeyShare(dataByUser.keySet())) {
            // A merchant demoted to USER (or locked) keeps its endpoints, but nothing is queued for them.
            if (!ownerIsMerchant.computeIfAbsent(endpoint.getUserId(), userQueryService::isActiveMerchant)) {
                continue;
            }
            // routing_key is NOT NULL but unused for webhooks: the event type is stored there.
            outboxService.appendWebhook(endpoint.getId(), new OutboxMessage(aggregateType, aggregateId, eventType,
                    eventType, dataByUser.get(endpoint.getUserId())));
        }
    }
}
