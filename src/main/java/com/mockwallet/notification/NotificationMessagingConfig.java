package com.mockwallet.notification;

import com.mockwallet.infrastructure.messaging.MessagingTopology;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Queues of the notification module.
 * <ul>
 *   <li>{@value #QUEUE}: durable QUORUM queue (replicated, survives broker restarts) bound to
 *       wallet.events with "transaction.#". {@code x-delivery-limit}: a message requeued
 *       {@value #DELIVERY_LIMIT} times (consumer keeps failing) is dead-lettered instead of looping forever.</li>
 *   <li>{@value #DEAD_LETTER_QUEUE}: durable DLQ behind wallet.events.dlx. Receives rejected
 *       (malformed) messages and the ones over the delivery limit, for a human to inspect.</li>
 * </ul>
 */
@Configuration
public class NotificationMessagingConfig {

    public static final String QUEUE = "notification.transactions";
    public static final String DEAD_LETTER_QUEUE = "notification.transactions.dlq";
    static final String ROUTING_PATTERN = "transaction.#";
    static final int DELIVERY_LIMIT = 5;

    @Bean
    Declarables notificationQueues() {
        Queue queue = QueueBuilder.durable(QUEUE)
                .quorum()
                .deliveryLimit(DELIVERY_LIMIT)
                .deadLetterExchange(MessagingTopology.DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(DEAD_LETTER_QUEUE)
                .build();
        Queue deadLetters = QueueBuilder.durable(DEAD_LETTER_QUEUE).quorum().build();
        return new Declarables(queue, deadLetters,
                new Binding(QUEUE, Binding.DestinationType.QUEUE, MessagingTopology.EVENTS_EXCHANGE, ROUTING_PATTERN, null),
                new Binding(DEAD_LETTER_QUEUE, Binding.DestinationType.QUEUE, MessagingTopology.DEAD_LETTER_EXCHANGE,
                        DEAD_LETTER_QUEUE, null));
    }
}
