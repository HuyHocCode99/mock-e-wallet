package com.mockwallet.infrastructure.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.messaging.MessagingTopology;
import com.mockwallet.notification.NotificationMessagingConfig;
import com.mockwallet.notification.NotificationSender;
import com.mockwallet.notification.TransactionEvent;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.transaction.service.TransferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * End to end with a REAL RabbitMQ (Testcontainers): outbox -> relay (publisher confirms) ->
 * topic exchange -> quorum queue -> listener (manual ack, dedup) -> NotificationSender.
 * Needs Docker; without it JUnit reports the class as skipped (disabledWithoutDocker).
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
@DirtiesContext   // stops the listener containers when the class is done
class OutboxRabbitMqTest {

    @Container
    static final RabbitMQContainer RABBIT =
            new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.3.7-management-alpine"));

    @DynamicPropertySource
    static void rabbit(DynamicPropertyRegistry registry) {
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        registry.add("spring.rabbitmq.virtual-host", () -> "/");
        registry.add("spring.rabbitmq.listener.simple.auto-startup", () -> "true");
    }

    @Autowired TransferService transferService;
    @Autowired CashService cashService;
    @Autowired RegistrationService registrationService;
    @Autowired TransactionRepository transactions;
    @Autowired OutboxService outboxService;
    @Autowired OutboxEventRepository outbox;
    @Autowired OutboxRelay relay;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired AmqpAdmin amqpAdmin;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PlatformTransactionManager txManager;

    @SpyBean NotificationSender sender;

    TransactionTemplate tx;
    RegisterResponse alice;
    RegisterResponse bob;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        jdbc.update("UPDATE outbox_events SET next_attempt_at = now() WHERE status = 'PENDING' AND next_attempt_at < '2000-01-01'");
        alice = register("Alice");
        bob = register("Bob");
        cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("1000"), null, "seed", key()));
    }

    @Test
    void committedTransferProducesExactlyOneEventAndOneNotificationPerUser() {
        UUID txId = transferService.transferMoney(new TransferCommand(alice.userId(), bob.phone(),
                new BigDecimal("300"), null, "t", key())).response().transactionId();
        List<OutboxEvent> rows = outbox.findByAggregateId(txId);
        assertThat(rows).hasSize(1);
        UUID eventId = rows.get(0).getId();

        dueFirst(eventId);
        assertThat(relay.relayBatch(1)).isEqualTo(1);
        assertThat(outbox.findById(eventId).orElseThrow().getStatus()).isEqualTo(OutboxStatus.PUBLISHED);

        verify(sender, timeout(10_000)).send(eq(alice.userId()), argThat(e -> e.eventId().equals(eventId)),
                eq(TransactionEvent.Direction.OUT));
        verify(sender, timeout(10_000)).send(eq(bob.userId()), argThat(e -> e.eventId().equals(eventId)),
                eq(TransactionEvent.Direction.IN));
        await().atMost(Duration.ofSeconds(10)).until(() -> markers(eventId) == 1);
    }

    @Test
    void rolledBackTransactionProducesNoEvent() {
        UUID[] txId = new UUID[1];
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            txId[0] = cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("70"), null, null, key()))
                    .response().transactionId();
            throw new IllegalStateException("simulated failure before commit");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(transactions.findById(txId[0])).isEmpty();
        assertThat(outbox.findByAggregateId(txId[0])).isEmpty();   // nothing for the relay to publish, ever
        verify(sender, after(1_000).never()).send(any(), argThat(e -> e.transactionId().equals(txId[0])), any());
    }

    @Test
    void unroutableEventIsRetriedUntilTheBrokerAcceptsIt() {
        String routingKey = "test.retry." + UUID.randomUUID();
        UUID eventId = tx.execute(s -> outboxService.append(new OutboxMessage("TEST", UUID.randomUUID(),
                "test.retry", routingKey, objectMapper.createObjectNode().put("n", 1))));
        dueFirst(eventId);

        // No queue is bound to this key: the broker returns the message (mandatory), so it is NOT published.
        relay.relayBatch(1);
        OutboxEvent failed = outbox.findById(eventId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failed.getAttempts()).isEqualTo(1);
        assertThat(failed.getLastError()).contains("Unroutable");

        // The cause is fixed (a queue now listens on that key); the retry, once due, succeeds.
        String queue = "test.retry.q." + eventId;
        // durable: RabbitMQ 4.x refuses transient non-exclusive queues (deprecated feature); deleted in finally
        amqpAdmin.declareQueue(new Queue(queue, true, false, false));
        amqpAdmin.declareBinding(new Binding(queue, Binding.DestinationType.QUEUE,
                MessagingTopology.EVENTS_EXCHANGE, routingKey, null));
        try {
            dueFirst(eventId);
            relay.relayBatch(1);

            OutboxEvent published = outbox.findById(eventId).orElseThrow();
            assertThat(published.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
            assertThat(published.getAttempts()).isEqualTo(1);
            Message received = rabbitTemplate.receive(queue, 5_000);
            assertThat(received).isNotNull();
            assertThat(received.getMessageProperties().getMessageId()).isEqualTo(eventId.toString());
        } finally {
            amqpAdmin.deleteQueue(queue);
        }
    }

    @Test
    void sameEventDeliveredTwiceIsHandledOnce() throws Exception {
        UUID eventId = UUID.randomUUID();
        String body = """
                {"eventId":"%s","eventType":"transaction.completed","data":{"transactionId":"%s",
                 "transactionType":"CASH_IN","recipients":[{"userId":"%s","direction":"IN"}]}}
                """.formatted(eventId, UUID.randomUUID(), alice.userId());

        rabbitTemplate.send(MessagingTopology.EVENTS_EXCHANGE, "transaction.cash_in.completed", json(body, eventId));
        rabbitTemplate.send(MessagingTopology.EVENTS_EXCHANGE, "transaction.cash_in.completed", json(body, eventId));

        verify(sender, timeout(10_000)).send(eq(alice.userId()), argThat(e -> e.eventId().equals(eventId)), any());
        await().atMost(Duration.ofSeconds(10)).until(() ->
                amqpAdmin.getQueueInfo(NotificationMessagingConfig.QUEUE).getMessageCount() == 0);
        Thread.sleep(500);   // give the second copy every chance to be (wrongly) handled
        verify(sender, times(1)).send(eq(alice.userId()), argThat(e -> e.eventId().equals(eventId)), any());
        assertThat(markers(eventId)).isEqualTo(1);
    }

    @Test
    void malformedMessageEndsInTheDeadLetterQueue() {
        String messageId = UUID.randomUUID().toString();
        MessageProperties props = new MessageProperties();
        props.setMessageId(messageId);
        rabbitTemplate.send(MessagingTopology.EVENTS_EXCHANGE, "transaction.transfer.completed",
                new Message("{not json".getBytes(StandardCharsets.UTF_8), props));

        Message dead = rabbitTemplate.receive(NotificationMessagingConfig.DEAD_LETTER_QUEUE, 10_000);
        assertThat(dead).isNotNull();
        assertThat(dead.getMessageProperties().getMessageId()).isEqualTo(messageId);
    }

    // ------------------------------------------------------------------ helpers

    private static org.mockito.verification.VerificationAfterDelay after(long millis) {
        return org.mockito.Mockito.after(millis);
    }

    private static Message json(String body, UUID eventId) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(eventId.toString());
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        return new Message(body.getBytes(StandardCharsets.UTF_8), props);
    }

    private void dueFirst(UUID eventId) {
        jdbc.update("UPDATE outbox_events SET next_attempt_at = 'epoch' WHERE id = ?", eventId);
    }

    private int markers(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE consumer = 'notification' AND event_id = ?",
                Integer.class, eventId);
    }

    private RegisterResponse register(String name) {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
