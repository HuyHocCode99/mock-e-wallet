package com.mockwallet.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

/**
 * Consumes "transaction.completed" events and notifies every recipient. Delivery is at-least-once,
 * so the handler deduplicates, and acks MANUALLY only once the event is handled:
 * <ol>
 *   <li>malformed -> basicReject(requeue=false) -> DLQ (retrying cannot fix it);</li>
 *   <li>event marker ("notification", eventId) already there -> every recipient was notified: ack;</li>
 *   <li>for each recipient: its marker ("notification:&lt;userId&gt;", eventId) there -> skip; else send
 *       (outside any DB transaction), THEN insert its marker. A failure -> basicNack(requeue=true); the
 *       redelivery skips the recipients already notified (review F04: a per-event marker re-notified A
 *       when B failed). After x-delivery-limit redeliveries the queue dead-letters the message;</li>
 *   <li>insert the event marker, basicAck.</li>
 * </ol>
 * Trade-off of "send, then mark": a crash between the send and the marker re-notifies THAT recipient
 * once on redelivery, but a notification is never lost (the old "marker first" order lost it). The
 * sender passes (eventId, userId) as the provider's idempotency key, which removes that duplicate too.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class TransactionNotificationListener {

    static final String CONSUMER = "notification";

    private final ObjectMapper objectMapper;
    private final ProcessedEventStore processedEvents;
    private final NotificationSender sender;

    /** Dedup key of one recipient's notification (fits processed_events.consumer, VARCHAR(100)). */
    static String recipientConsumer(UUID userId) {
        return CONSUMER + ":" + userId;
    }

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
            if (processedEvents.isProcessed(CONSUMER, event.eventId())) {
                log.info("Duplicate event {} ignored (already notified)", event.eventId());
                channel.basicAck(tag, false);
                return;
            }
            for (TransactionEvent.Recipient r : event.recipients()) {
                String consumer = recipientConsumer(r.userId());
                if (processedEvents.isProcessed(consumer, event.eventId())) {
                    continue; // notified by an earlier delivery that failed on another recipient
                }
                sender.send(r.userId(), event, r.direction());
                processedEvents.markProcessed(consumer, event.eventId());
            }
            processedEvents.markProcessed(CONSUMER, event.eventId());
        } catch (RuntimeException e) {
            // Provider or DB failure: the recipients already marked are skipped on the redelivery.
            log.warn("Notification for event {} failed, will be redelivered: {}",
                    event.eventId(), e.getClass().getSimpleName());
            channel.basicNack(tag, false, true);
            return;
        }
        channel.basicAck(tag, false);
    }
}
