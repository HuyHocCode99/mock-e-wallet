-- Task 16: outbox relay to RabbitMQ + idempotent notification consumer.

-- Stuck-row recovery: finds rows left in PROCESSING by an instance that died mid-publish.
-- updated_at = claim time (set by trg_outbox_events_updated_at when the row became PROCESSING).
-- Partial index: PROCESSING rows are few, so this stays tiny however big the table grows.
CREATE INDEX idx_outbox_processing ON outbox_events (updated_at) WHERE status = 'PROCESSING';

-- Consumer-side deduplication. Delivery is at-least-once (outbox re-publish, broker redelivery),
-- so each consumer records the event ids it has handled. PK = one row per (consumer, event).
CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     UUID         NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_processed_events PRIMARY KEY (consumer, event_id)
);
CREATE INDEX idx_processed_events_processed_at ON processed_events (processed_at);
