package com.mockwallet.infrastructure.messaging;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.boot.autoconfigure.amqp.RabbitTemplateCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Shared RabbitMQ exchanges. RabbitAdmin declares every {@link Declarables} bean when the first
 * connection opens (idempotent: re-declaring with the same arguments is a no-op).
 * Each consuming module declares its own queues (see notification.NotificationMessagingConfig).
 */
@Slf4j
@Configuration
public class MessagingTopology {

    /** Durable topic exchange for every domain event; routing key = "transaction.<type>.completed". */
    public static final String EVENTS_EXCHANGE = "wallet.events";

    /** Durable direct exchange receiving messages consumers rejected or could not handle (DLQ). */
    public static final String DEAD_LETTER_EXCHANGE = "wallet.events.dlx";

    @Bean
    Declarables walletExchanges() {
        return new Declarables(
                ExchangeBuilder.topicExchange(EVENTS_EXCHANGE).durable(true).build(),
                ExchangeBuilder.directExchange(DEAD_LETTER_EXCHANGE).durable(true).build());
    }

    /**
     * Unroutable messages are also attached to their CorrelationData (the outbox reads it there);
     * this callback only replaces Spring's "no callback available" warning. Ids only, no payload.
     */
    @Bean
    RabbitTemplateCustomizer returnsLogging() {
        return template -> template.setReturnsCallback(returned -> log.debug(
                "Message {} returned by the broker: {} (routing key {})",
                returned.getMessage().getMessageProperties().getMessageId(),
                returned.getReplyText(), returned.getRoutingKey()));
    }
}
