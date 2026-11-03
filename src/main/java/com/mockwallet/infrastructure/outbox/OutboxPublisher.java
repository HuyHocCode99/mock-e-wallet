package com.mockwallet.infrastructure.outbox;

import com.mockwallet.infrastructure.messaging.MessagingTopology;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends claimed events to RabbitMQ and reports, per event, whether the BROKER accepted it
 * (publisher confirm = ack AND not returned as unroutable). Never runs inside a DB transaction.
 */
@Component
@RequiredArgsConstructor
public class OutboxPublisher {

    private static final int MAX_ERROR_LENGTH = 500;

    private final RabbitTemplate rabbitTemplate;

    public record Result(UUID eventId, boolean published, String error) {

        static Result ok(UUID eventId) {
            return new Result(eventId, true, null);
        }

        static Result failed(UUID eventId, String error) {
            return new Result(eventId, false, truncate(error));
        }
    }

    private record InFlight(UUID eventId, CorrelationData correlation) {
    }

    /**
     * Sends the whole batch first, then waits for all confirms against ONE deadline, so a batch
     * takes about one round trip instead of one per message.
     */
    public List<Result> publish(List<ClaimedEvent> events, Duration confirmTimeout) {
        List<Result> results = new ArrayList<>(events.size());
        List<InFlight> inFlight = new ArrayList<>(events.size());
        for (ClaimedEvent event : events) {
            CorrelationData correlation = new CorrelationData(event.id().toString());
            try {
                rabbitTemplate.send(MessagingTopology.EVENTS_EXCHANGE, event.routingKey(), toMessage(event), correlation);
                inFlight.add(new InFlight(event.id(), correlation));
            } catch (AmqpException e) {
                results.add(Result.failed(event.id(), describe(e)));    // e.g. broker unreachable
            }
        }
        long deadline = System.nanoTime() + confirmTimeout.toNanos();
        for (InFlight f : inFlight) {
            results.add(awaitConfirm(f, deadline));
        }
        return results;
    }

    private static Result awaitConfirm(InFlight f, long deadline) {
        try {
            long remaining = Math.max(0, deadline - System.nanoTime());
            CorrelationData.Confirm confirm = f.correlation().getFuture().get(remaining, TimeUnit.NANOSECONDS);
            if (!confirm.isAck()) {
                return Result.failed(f.eventId(), "Broker nack: " + confirm.getReason());
            }
            // Set by Spring AMQP before the confirm completes. Mandatory + no matching queue = lost
            // message: treat it as a failure to retry, not as published.
            ReturnedMessage returned = f.correlation().getReturned();
            if (returned != null) {
                return Result.failed(f.eventId(), "Unroutable: " + returned.getReplyText()
                        + " (routing key " + returned.getRoutingKey() + ")");
            }
            return Result.ok(f.eventId());
        } catch (TimeoutException e) {
            // Outcome unknown: the broker may still have it. Retrying is safe, consumers deduplicate.
            return Result.failed(f.eventId(), "No broker confirm within the timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.failed(f.eventId(), "Interrupted while waiting for the broker confirm");
        } catch (ExecutionException e) {
            return Result.failed(f.eventId(), describe(e.getCause()));
        }
    }

    private static Message toMessage(ClaimedEvent event) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);   // survives a broker restart (durable queue)
        props.setMessageId(event.id().toString());               // consumers deduplicate on it
        props.setType(event.eventType());
        props.setTimestamp(new Date());
        props.setHeader("x-aggregate-id", event.aggregateId().toString());
        return new Message(event.payload().getBytes(StandardCharsets.UTF_8), props);
    }

    private static String describe(Throwable t) {
        return t == null ? "Unknown error" : t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    private static String truncate(String s) {
        return s == null || s.length() <= MAX_ERROR_LENGTH ? s : s.substring(0, MAX_ERROR_LENGTH);
    }
}
