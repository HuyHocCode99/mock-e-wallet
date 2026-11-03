package com.mockwallet.transaction.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mockwallet.infrastructure.outbox.OutboxMessage;
import com.mockwallet.infrastructure.outbox.OutboxService;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.webhook.service.WebhookEventService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Builds the "transaction.completed" outbox events (RabbitMQ + merchant webhooks). MANDATORY: called inside the money transaction,
 * after the booking, so the event exists if and only if the money moved.
 *
 * Payload = what a notification needs and nothing more: ids, type, amount, currency, time and
 * which users to notify (IN/OUT). Never balances, phone numbers, descriptions or the admin id.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class TransactionEvents {

    static final String AGGREGATE_TYPE = "TRANSACTION";
    static final String COMPLETED = "transaction.completed";

    enum Direction { IN, OUT }

    record Recipient(UUID userId, Direction direction) {
    }

    private final OutboxService outboxService;
    private final WebhookEventService webhookEvents;
    private final ObjectMapper objectMapper;

    UUID completed(Transaction tx, List<Recipient> recipients) {
        ObjectNode data = objectMapper.createObjectNode();
        data.put("transactionId", tx.getId().toString());
        data.put("transactionType", tx.getType().name());
        data.put("amount", tx.getAmount().toPlainString());   // money as a string, like the REST API
        data.put("currency", tx.getCurrency());
        data.put("completedAt", tx.getCompletedAt().toString());
        if (tx.getReversalOfId() != null) {
            data.put("reversalOfId", tx.getReversalOfId().toString());
        }
        // One entry per user (a user appears once even if several of their lines moved).
        Map<UUID, Direction> unique = new LinkedHashMap<>();
        recipients.forEach(r -> unique.putIfAbsent(r.userId(), r.direction()));
        ArrayNode list = data.putArray("recipients");
        unique.forEach((userId, direction) ->
                list.addObject().put("userId", userId.toString()).put("direction", direction.name()));

        UUID eventId = outboxService.append(new OutboxMessage(AGGREGATE_TYPE, tx.getId(), COMPLETED, routingKey(tx.getType()), data));

        // Merchant webhooks (Task 17): each user's endpoints get ONLY that user's view (own direction,
        // no other user ids). One indexed lookup when nobody involved has an endpoint.
        Map<UUID, ObjectNode> webhookData = new LinkedHashMap<>();
        unique.forEach((userId, direction) -> {
            ObjectNode d = data.deepCopy();
            d.remove("recipients");
            d.put("direction", direction.name());
            webhookData.put(userId, d);
        });
        webhookEvents.enqueue(COMPLETED, AGGREGATE_TYPE, tx.getId(), webhookData);
        return eventId;
    }

    /** transaction.transfer.completed, transaction.cash_in.completed, ... (queues bind "transaction.#"). */
    static String routingKey(TransactionType type) {
        return "transaction." + type.name().toLowerCase(Locale.ROOT) + ".completed";
    }
}
