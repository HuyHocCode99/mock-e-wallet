package com.mockwallet.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Consumes "transaction.completed" events and notifies every recipient. Delivery is at-least-once,
 * so the handler is idempotent on the event id, and acks MANUALLY only once the event is handled:
 * <ol>
 *   <li>malformed -> basicReject(requeue=false) -> DLQ (retrying cannot fix it);</li>
 *   <li>insert the dedup marker (auto-commit). Already there -> duplicate: ack and stop;</li>
 *   <li>send, outside any DB transaction. Failure -> remove the marker and basicNack(requeue=true);
 *       after x-delivery-limit redeliveries the queue dead-letters the message;</li>
 *   <li>basicAck.</li>
 * </ol>
 * Trade-off of "marker first": if the process dies between 2 and 3 that notification is lost
 * (at-most-once for the side effect), but a duplicate delivery can never notify twice.
 * Crash after 3 but before 4: the broker redelivers, the marker exists, it is only acked.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class TransactionNotificationListener {

    static final String CONSUMER = "notification";

    private final ObjectMapper objectMapper;
    private final ProcessedEventStore processedEvents;
    private final NotificationSender sender;

    @RabbitListener(queues = NotificationMessagingConfig.QUEUE, ackMode = "MANUAL")
    void onTransactionEvent(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();

        TransactionEvent event;
        try {
            event = TransactionEvent.parse(objectMapper, message);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Malformed event (messageId {}) sent to the DLQ: {}",
                    message.getMessageProperties().getMessageId(), e.getClass().getSimpleName());
            channel.basicReject(tag, false);
            return;
        }

        try {
            if (!processedEvents.markProcessed(CONSUMER, event.eventId())) {
                log.info("Duplicate event {} ignored (already notified)", event.eventId());
                channel.basicAck(tag, false);
                return;
            }
        } catch (RuntimeException e) {
            // DB unavailable: we cannot know whether it is a duplicate, so try again later.
            log.warn("Cannot record event {}: {}", event.eventId(), e.getClass().getSimpleName());
            channel.basicNack(tag, false, true);
            return;
        }

        try {
            for (TransactionEvent.Recipient r : event.recipients()) {
                sender.send(r.userId(), event, r.direction());
            }
        } catch (RuntimeException e) {
            log.warn("Notification for event {} failed, will be redelivered: {}",
                    event.eventId(), e.getClass().getSimpleName());
            processedEvents.unmark(CONSUMER, event.eventId());
            channel.basicNack(tag, false, true);
            return;
        }
        channel.basicAck(tag, false);
    }
}
