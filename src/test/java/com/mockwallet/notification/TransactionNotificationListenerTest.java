package com.mockwallet.notification;

import com.mockwallet.infrastructure.outbox.OutboxPublisher;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The listener method called directly (no broker): dedup on the real processed_events table,
 * ack/reject/nack checked on a mocked channel. OutboxRabbitMqTest repeats this through RabbitMQ.
 */
@SpringBootTest
@AutoConfigureMockMvc   // same context as AdminOutboxApiTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class TransactionNotificationListenerTest {

    @Autowired TransactionNotificationListener listener;
    @Autowired JdbcTemplate jdbc;

    @MockBean NotificationSender sender;
    @MockBean OutboxPublisher publisher;   // same mocks as OutboxTest = one shared Spring context

    Channel channel;
    UUID alice;
    UUID bob;

    @BeforeEach
    void setUp() {
        channel = mock(Channel.class);
        alice = UUID.randomUUID();
        bob = UUID.randomUUID();
    }

    @Test
    void duplicateDeliveryNotifiesOnlyOnceAndIsStillAcked() throws Exception {
        UUID eventId = UUID.randomUUID();

        listener.onTransactionEvent(transferEvent(eventId, 1), channel);
        listener.onTransactionEvent(transferEvent(eventId, 2), channel);   // redelivery / outbox re-publish

        verify(sender, times(1)).send(eq(alice), argThat(e -> e.eventId().equals(eventId)), eq(TransactionEvent.Direction.OUT));
        verify(sender, times(1)).send(eq(bob), argThat(e -> e.eventId().equals(eventId)), eq(TransactionEvent.Direction.IN));
        verify(channel).basicAck(1, false);
        verify(channel).basicAck(2, false);   // the duplicate is acked too, or it would come back forever
        assertThat(markers(eventId)).isEqualTo(1);
    }

    @Test
    void malformedMessageIsRejectedToTheDeadLetterQueue() throws Exception {
        listener.onTransactionEvent(message("{not json", UUID.randomUUID().toString(), 7), channel);

        verify(channel).basicReject(7, false);   // requeue=false -> DLX -> DLQ
        verify(sender, never()).send(any(), any(), any());
    }

    @Test
    void messageIdThatDoesNotMatchTheEventIdIsRejected() throws Exception {
        UUID eventId = UUID.randomUUID();
        listener.onTransactionEvent(message(body(eventId), UUID.randomUUID().toString(), 8), channel);

        verify(channel).basicReject(8, false);
        assertThat(markers(eventId)).isZero();
    }

    @Test
    void failedSendIsRequeuedAndTheRedeliveryNotifies() throws Exception {
        UUID eventId = UUID.randomUUID();
        doThrow(new IllegalStateException("provider down")).doNothing().when(sender).send(any(), any(), any());

        listener.onTransactionEvent(transferEvent(eventId, 1), channel);
        verify(channel).basicNack(1, false, true);
        assertThat(markers(eventId)).isZero();        // no marker: the retry is not a "duplicate"

        doNothing().when(sender).send(any(), any(), any());
        listener.onTransactionEvent(transferEvent(eventId, 2), channel);
        verify(channel).basicAck(2, false);
        assertThat(markers(eventId)).isEqualTo(1);
    }

    /** Review F04: Alice notified, Bob's send fails. The redelivery notifies Bob only, not Alice again. */
    @Test
    void partialFailureRedeliveryNotifiesOnlyTheRecipientsLeft() throws Exception {
        UUID eventId = UUID.randomUUID();
        doThrow(new IllegalStateException("provider down")).doNothing()
                .when(sender).send(eq(bob), any(), any());

        listener.onTransactionEvent(transferEvent(eventId, 1), channel);
        verify(channel).basicNack(1, false, true);
        assertThat(markers(eventId)).isZero();                               // event not done yet
        assertThat(recipientMarkers(eventId)).isEqualTo(1);                  // but Alice is

        listener.onTransactionEvent(transferEvent(eventId, 2), channel);
        verify(channel).basicAck(2, false);
        verify(sender, times(1)).send(eq(alice), any(), eq(TransactionEvent.Direction.OUT));
        verify(sender, times(2)).send(eq(bob), any(), eq(TransactionEvent.Direction.IN));
        assertThat(markers(eventId)).isEqualTo(1);
        assertThat(recipientMarkers(eventId)).isEqualTo(2);
    }

    // ------------------------------------------------------------------ helpers

    private Message transferEvent(UUID eventId, long deliveryTag) {
        return message(body(eventId), eventId.toString(), deliveryTag);
    }

    private String body(UUID eventId) {
        return """
                {"eventId":"%s","eventType":"transaction.completed","aggregateType":"TRANSACTION",
                 "aggregateId":"%s","occurredAt":"2026-11-03T10:00:00Z",
                 "data":{"transactionId":"%s","transactionType":"TRANSFER","amount":"300.0000","currency":"VND",
                         "recipients":[{"userId":"%s","direction":"OUT"},{"userId":"%s","direction":"IN"}]}}
                """.formatted(eventId, eventId, eventId, alice, bob);
    }

    private static Message message(String body, String messageId, long deliveryTag) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(messageId);
        props.setDeliveryTag(deliveryTag);
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        return new Message(body.getBytes(StandardCharsets.UTF_8), props);
    }

    private int recipientMarkers(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE consumer LIKE 'notification:%' AND event_id = ?",
                Integer.class, eventId);
    }

    private int markers(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, TransactionNotificationListener.CONSUMER, eventId);
    }
}
