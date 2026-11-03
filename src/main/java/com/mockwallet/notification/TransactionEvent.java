package com.mockwallet.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Message;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The part of a "transaction.completed" event the notification module needs. Parsing is strict:
 * anything unexpected is a malformed message (rejected to the DLQ), never guessed at.
 */
public record TransactionEvent(UUID eventId, UUID transactionId, String transactionType, List<Recipient> recipients) {

    public enum Direction { IN, OUT }

    public record Recipient(UUID userId, Direction direction) {
    }

    static TransactionEvent parse(ObjectMapper objectMapper, Message message) throws IOException {
        JsonNode root = objectMapper.readTree(message.getBody());
        UUID eventId = uuid(root, "eventId");
        String messageId = message.getMessageProperties().getMessageId();
        if (messageId != null && !messageId.equals(eventId.toString())) {
            throw new IllegalArgumentException("messageId does not match eventId");
        }
        JsonNode data = root.path("data");
        JsonNode recipientsNode = data.path("recipients");
        if (!recipientsNode.isArray() || recipientsNode.isEmpty()) {
            throw new IllegalArgumentException("recipients missing");
        }
        List<Recipient> recipients = new ArrayList<>();
        for (JsonNode r : recipientsNode) {
            recipients.add(new Recipient(uuid(r, "userId"), Direction.valueOf(text(r, "direction"))));
        }
        return new TransactionEvent(eventId, uuid(data, "transactionId"), text(data, "transactionType"),
                List.copyOf(recipients));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        if (!v.isTextual() || v.asText().isBlank()) {
            throw new IllegalArgumentException(field + " missing");
        }
        return v.asText();
    }

    private static UUID uuid(JsonNode node, String field) {
        return UUID.fromString(text(node, field));   // IllegalArgumentException when not a UUID
    }
}
