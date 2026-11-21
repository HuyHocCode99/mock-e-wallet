package com.mockwallet.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Mock push/SMS channel: logs instead of calling a provider. A real provider call (HTTP) belongs
 * exactly here, OUTSIDE any database transaction (rule 5), and should pass the eventId as the
 * provider's idempotency key together with the userId (eventId + ":" + userId): the listener is
 * at-least-once per recipient, so a crash after a send can repeat that one call.
 */
@Slf4j
@Component
public class NotificationSender {

    public void send(UUID userId, TransactionEvent event, TransactionEvent.Direction direction) {
        // Ids only: no amount, balance or phone number in the log.
        log.info("[MOCK NOTIFICATION] Sent to user {}: {} {} (transaction {})",
                userId, event.transactionType(), direction, event.transactionId());
    }
}
