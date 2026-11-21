package com.mockwallet.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Dedup markers in processed_events (PK consumer + event_id; consumer is "notification" for the whole
 * event or "notification:<userId>" for one recipient). Plain JDBC, each statement
 * auto-committed: the consumer must not hold a DB transaction while it sends the notification.
 *
 * Why a table rather than Redis SETNX: it is durable (a Redis flush or eviction would let old
 * events be handled again), it lives next to the data it protects, and the project keeps Redis
 * for counters only.
 */
@Component
@RequiredArgsConstructor
class ProcessedEventStore {

    private final JdbcTemplate jdbc;

    /** @return true if this consumer had NOT seen the event yet (and now has) */
    boolean markProcessed(String consumer, UUID eventId) {
        return jdbc.update("""
                INSERT INTO processed_events (consumer, event_id) VALUES (?, ?)
                ON CONFLICT (consumer, event_id) DO NOTHING
                """, consumer, eventId) == 1;
    }

    boolean isProcessed(String consumer, UUID eventId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM processed_events WHERE consumer = ? AND event_id = ?)",
                Boolean.class, consumer, eventId));
    }

    /** One cleanup batch, oldest first (idx_processed_events_processed_at), SKIP LOCKED. */
    int deleteOlderThan(Duration retention, int batchSize) {
        return jdbc.update("""
                DELETE FROM processed_events
                 WHERE (consumer, event_id) IN (SELECT consumer, event_id
                                                  FROM processed_events
                                                 WHERE processed_at < now() - make_interval(secs => ?)
                                                 ORDER BY processed_at
                                                 LIMIT ?
                                                   FOR UPDATE SKIP LOCKED)
                """, retention.toMillis() / 1000.0, batchSize);
    }
}
