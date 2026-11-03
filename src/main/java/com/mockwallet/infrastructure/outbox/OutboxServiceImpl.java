package com.mockwallet.infrastructure.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class OutboxServiceImpl implements OutboxService {

    private final EntityManager entityManager;
    private final ObjectMapper objectMapper;

    @Override
    public UUID append(OutboxMessage message) {
        return store(OutboxDestination.RABBITMQ, null, message);
    }

    @Override
    public UUID appendWebhook(UUID webhookEndpointId, OutboxMessage message) {
        Objects.requireNonNull(webhookEndpointId, "webhookEndpointId");
        return store(OutboxDestination.WEBHOOK, webhookEndpointId, message);
    }

    private UUID store(OutboxDestination destination, UUID webhookEndpointId, OutboxMessage message) {
        UUID eventId = UUID.randomUUID();

        // Envelope shared by every event type; consumers deduplicate on eventId.
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", message.eventType());
        envelope.put("aggregateType", message.aggregateType());
        envelope.put("aggregateId", message.aggregateId().toString());
        envelope.put("occurredAt", Instant.now().toString());
        envelope.set("data", message.data());

        // persist (not repository.save): the id is assigned here, save() would SELECT it first.
        entityManager.persist(OutboxEvent.builder()
                .id(eventId)
                .destination(destination)
                .webhookEndpointId(webhookEndpointId)
                .aggregateType(message.aggregateType())
                .aggregateId(message.aggregateId())
                .eventType(message.eventType())
                .routingKey(message.routingKey())
                .payload(envelope)
                .status(OutboxStatus.PENDING)
                .attempts(0)
                .build());
        return eventId;
    }
}
